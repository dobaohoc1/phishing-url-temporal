"""Train/evaluate một model DL, lưu runs theo chuẩn tái lập.

Ví dụ:
  python -m phishing_dl.train --config configs/base.yaml --model hybrid --seed 42
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
import random
import sys
import time
from pathlib import Path

os.environ.setdefault("KMP_DUPLICATE_LIB_OK", "TRUE")
os.environ.setdefault("OMP_NUM_THREADS", "1")
os.environ.setdefault("CUBLAS_WORKSPACE_CONFIG", ":4096:8")

import numpy as np
import torch
import yaml
from torch import nn
from torch.utils.data import DataLoader, Dataset

from . import metrics
from .data import (
    Split,
    fit_preprocessing,
    dedup,
    load_dataset,
    prepare_arrays,
    print_split_stats,
    temporal_group_split,
)
from .models import build_model


class UrlDataset(Dataset):
    def __init__(self, x_char: np.ndarray, x_lex: np.ndarray | None, y: np.ndarray):
        self.x_char = torch.from_numpy(x_char).long()
        self.x_lex = torch.from_numpy(x_lex).float() if x_lex is not None else None
        self.y = torch.from_numpy(y).float()

    def __len__(self) -> int:
        return len(self.y)

    def __getitem__(self, i: int):
        if self.x_lex is None:
            return self.x_char[i], self.y[i]
        return self.x_char[i], self.x_lex[i], self.y[i]


def set_seed(seed: int, *, deterministic: bool = False) -> None:
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.use_deterministic_algorithms(True, warn_only=not deterministic)


def make_loader(x_char, x_lex, y, batch_size: int, shuffle: bool) -> DataLoader:
    ds = UrlDataset(x_char, x_lex, y)
    return DataLoader(ds, batch_size=batch_size, shuffle=shuffle, num_workers=0)


@torch.no_grad()
def predict_logits(model: nn.Module, loader: DataLoader, device: torch.device) -> np.ndarray:
    model.eval()
    out: list[np.ndarray] = []
    for batch in loader:
        if len(batch) == 2:
            xb, yb = batch
            xl = None
        else:
            xb, xl, yb = batch
        xb = xb.to(device)
        xl = xl.to(device) if xl is not None else None
        out.append(model(xb, xl).detach().cpu().numpy())
    return np.concatenate(out) if out else np.array([])


@torch.no_grad()
def predict(model: nn.Module, loader: DataLoader, device: torch.device) -> np.ndarray:
    logits = predict_logits(model, loader, device)
    return 1.0 / (1.0 + np.exp(-logits))


def evaluate_split(model, loader, y, device) -> tuple[np.ndarray, dict[str, float]]:
    p = predict(model, loader, device)
    return p, {
        "auroc": metrics.roc_auc(y, p),
        "auprc": metrics.average_precision(y, p),
        "r_at_1fpr": metrics.recall_at_fpr(y, p, 0.01),
    }


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--config", default="configs/base.yaml")
    ap.add_argument("--model", default=None, help="override model name")
    ap.add_argument("--seed", type=int, default=None)
    ap.add_argument("--limit", type=int, default=None, help="giới hạn số dòng để smoke test")
    ap.add_argument("--data", default=None, help="override dataset path")
    ap.add_argument("--epochs", type=int, default=None, help="override epochs")
    ap.add_argument("--output", default=None)
    ap.add_argument("--device", choices=("cpu", "cuda"), default="cpu")
    ap.add_argument("--variant", default="full",
                    choices=("full", "no_lexical", "no_attention", "kernel5", "focal"))
    args = ap.parse_args(argv)

    config_bytes = Path(args.config).read_bytes()
    cfg = yaml.safe_load(config_bytes)
    model_name = args.model or cfg.get("model", "hybrid")
    seed = args.seed if args.seed is not None else int(cfg.get("seed", 42))
    if args.device == "cuda" and not torch.cuda.is_available():
        raise RuntimeError("CUDA được yêu cầu nhưng PyTorch không nhận GPU")
    set_seed(seed, deterministic=args.device == "cuda")
    torch.set_num_threads(1)
    device = torch.device(args.device)
    device_name = torch.cuda.get_device_name(device) if device.type == "cuda" else "CPU"
    print(f"[device] {device_name} | PyTorch {torch.__version__}", flush=True)

    data_path = args.data or cfg.get("data", "data/processed/dataset.csv")
    rows = load_dataset(data_path, limit=args.limit)
    rows, removed = dedup(rows)
    split: Split = temporal_group_split(rows, float(cfg.get("ratio1", 0.70)), float(cfg.get("ratio2", 0.15)))
    split.dedup_removed = removed
    print(f"[data] rows={len(rows)} removed={removed}")
    print_split_stats(split)

    max_len = int(cfg.get("max_len", 200))
    use_lexical = bool(cfg.get("use_lexical", True)) and args.variant != "no_lexical"
    preprocessing = fit_preprocessing([sample.url for sample in split.train], use_lexical)
    arr = prepare_arrays(split, max_len=max_len, use_lexical=use_lexical, preprocessing=preprocessing)
    vocab_size = int(arr["vocab_size"][0])
    lex_dim = int(arr["lex_dim"][0])

    batch_size = int(cfg.get("batch_size", 256))
    train_loader = make_loader(arr["x_char_train"], arr.get("x_lex_train"), arr["y_train"], batch_size, True)
    valid_loader = make_loader(arr["x_char_valid"], arr.get("x_lex_valid"), arr["y_valid"], batch_size, False)
    test_loader = make_loader(arr["x_char_test"], arr.get("x_lex_test"), arr["y_test"], batch_size, False)

    model = build_model(model_name, vocab_size, lex_dim, args.variant).to(device)
    pos = float(arr["y_train"].sum())
    neg = float(len(arr["y_train"]) - pos)
    pos_weight = torch.tensor([neg / max(1.0, pos)], dtype=torch.float32, device=device)
    criterion = nn.BCEWithLogitsLoss(pos_weight=pos_weight, reduction="none")
    opt = torch.optim.AdamW(model.parameters(), lr=float(cfg.get("lr", 1e-3)), weight_decay=float(cfg.get("weight_decay", 1e-4)))

    epochs = int(args.epochs if args.epochs is not None else cfg.get("epochs", 8))
    patience = int(cfg.get("patience", 3))
    best = -1.0
    best_state = None
    history = []
    t0 = time.time()
    for ep in range(1, epochs + 1):
        model.train()
        total = 0.0
        for batch in train_loader:
            if len(batch) == 2:
                xb, yb = batch
                xl = None
            else:
                xb, xl, yb = batch
            xb = xb.to(device)
            xl = xl.to(device) if xl is not None else None
            yb = yb.to(device)
            opt.zero_grad(set_to_none=True)
            logits = model(xb, xl)
            loss = criterion(logits, yb)
            if args.variant == "focal":
                p_correct = torch.sigmoid(logits * (2 * yb - 1))
                loss = loss * (1 - p_correct).square()
            loss = loss.mean()
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 5.0)
            opt.step()
            total += float(loss.item()) * len(yb)
        p_val, vm = evaluate_split(model, valid_loader, arr["y_valid"], device)
        vm["loss"] = total / max(1, len(split.train))
        vm["epoch"] = ep
        history.append(vm)
        print(f"[ep {ep}] loss={vm['loss']:.4f} val_auprc={vm['auprc']:.4f} "
              f"val_auroc={vm['auroc']:.4f} val_r1={vm['r_at_1fpr']:.4f}")
        if vm["auprc"] > best:
            best = vm["auprc"]
            best_state = {k: v.detach().clone() for k, v in model.state_dict().items()}
        elif ep - max(history, key=lambda x: x["auprc"])["epoch"] >= patience:
            print("[early-stop]")
            break

    if best_state is not None:
        model.load_state_dict(best_state)

    train_seconds = time.time() - t0
    val_logits = predict_logits(model, valid_loader, device)
    temperature = metrics.fit_temperature(val_logits, arr["y_valid"])
    p_val = 1.0 / (1.0 + np.exp(-val_logits / temperature))
    neg_valid = int(np.count_nonzero(arr["y_valid"] == 0))
    thr = metrics.threshold_at_fpr(arr["y_valid"], p_val, 0.01)
    inference_start = time.perf_counter()
    test_logits = predict_logits(model, test_loader, device)
    inference_seconds = time.perf_counter() - inference_start
    p_test = 1.0 / (1.0 + np.exp(-test_logits / temperature))
    p_test_raw = 1.0 / (1.0 + np.exp(-test_logits))
    test_metrics = metrics.summarize(arr["y_test"], p_test, thr)
    test_metrics["temperature"] = float(temperature)
    test_metrics["ece_raw"] = metrics.ece(arr["y_test"], p_test_raw)
    test_metrics["brier_raw"] = metrics.brier(arr["y_test"], p_test_raw)
    test_metrics["ece_cal"] = metrics.ece(arr["y_test"], p_test)
    test_metrics["brier_cal"] = metrics.brier(arr["y_test"], p_test)
    test_metrics["bootstrap_auroc_ci"] = metrics.bootstrap_ci(arr["y_test"], p_test, metrics.roc_auc, seed=seed)
    test_metrics["bootstrap_auprc_ci"] = metrics.bootstrap_ci(arr["y_test"], p_test, metrics.average_precision, seed=seed)
    drift = metrics.drift_report(arr["y_test"], p_test, arr["time_test"], threshold=thr)

    run_name = model_name if args.variant == "full" else f"{model_name}_{args.variant}"
    out_dir = Path(args.output or cfg.get("output") or f"runs/{run_name}_s{seed}")
    out_dir.mkdir(parents=True, exist_ok=True)
    meta = {
        "model": model_name,
        "seed": seed,
        "config": args.config,
        "config_sha256": hashlib.sha256(config_bytes).hexdigest(),
        "data_sha256": hashlib.sha256(Path(data_path).read_bytes()).hexdigest(),
        "source_manifest": json.loads(Path(data_path).with_name("source_manifest.json").read_text(encoding="utf-8"))
        if Path(data_path).with_name("source_manifest.json").is_file() else None,
        "variant": args.variant,
        "epochs_requested": epochs,
        "limit": args.limit,
        "data": data_path,
        "n_train": len(split.train),
        "n_valid": len(split.valid),
        "n_test": len(split.test),
        "dedup_removed": split.dedup_removed,
        "group_dropped": split.group_dropped,
        "vocab_size": vocab_size,
        "lex_dim": lex_dim,
        "max_len": max_len,
        "threshold_at_1fpr": thr,
        "params": int(sum(p.numel() for p in model.parameters())),
        "train_seconds": round(train_seconds, 2),
        "inference_seconds": round(inference_seconds, 4),
        "device": device.type,
        "device_name": device_name,
        "torch_version": str(torch.__version__),
        "deterministic_strict": args.device == "cuda",
        "validation_fpr_at_threshold": metrics.confusion(arr["y_valid"], p_val, thr)["fp"] / max(1, neg_valid),
    }
    with open(out_dir / "test_predictions.csv", "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["url", "label", "prob", "verification_time"])
        for u, y, p, t in zip(arr["url_test"], arr["y_test"], p_test, arr["time_test"]):
            w.writerow([u, int(y), f"{p:.9g}", t])
    weights = {name: value.cpu() for name, value in model.state_dict().items()}
    torch.save({"model": weights, "model_name": model_name, "variant": args.variant,
                "vocab_size": vocab_size, "lex_dim": lex_dim, "max_len": max_len,
                "preprocessing": preprocessing, "temperature": float(temperature),
                "threshold": float(thr)}, out_dir / "model.pt")
    meta["model_bytes"] = (out_dir / "model.pt").stat().st_size
    metrics_draft = out_dir / "metrics.json.tmp"
    metrics_draft.write_text(json.dumps({"meta": meta, "test": test_metrics, "drift": drift, "history": history}, indent=2, ensure_ascii=False), encoding="utf-8")
    metrics_draft.replace(out_dir / "metrics.json")
    print("\n[test]")
    print(json.dumps(test_metrics, indent=2, ensure_ascii=False))
    print(f"[saved] {out_dir}")


if __name__ == "__main__":
    main()
