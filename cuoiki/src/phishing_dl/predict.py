"""Chấm điểm chuỗi URL offline bằng checkpoint local."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
from urllib.parse import urlsplit

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
os.environ.setdefault("OMP_NUM_THREADS", "1")
os.environ.setdefault("MKL_NUM_THREADS", "1")
os.environ.setdefault("KMP_DUPLICATE_LIB_OK", "TRUE")

import torch
import yaml

from .data import dedup, encode_urls, fit_preprocessing, load_dataset, temporal_group_split
from .models import build_model
from .url_format import root_path


def is_http_url(url: str) -> bool:
    try:
        parsed = urlsplit(url)
        return parsed.scheme in {"http", "https"} and bool(parsed.hostname)
    except ValueError:
        return False


def default_checkpoint(project: Path) -> Path:
    current = project / "runs/bench_hybrid_s42"
    if (current / "metrics.json").exists() and (current / "model.pt").exists():
        return current / "model.pt"
    return project / "runs/main_hybrid_s42/model.pt"


def load_predictor(checkpoint_path: Path, data_path: Path | None = None, *, normalize_root=False):
    checkpoint = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
    preprocessing = checkpoint.get("preprocessing")
    temperature = checkpoint.get("temperature")
    threshold = checkpoint.get("threshold")
    if preprocessing is None:
        # Run trước đây cần dựng lại đúng phép biến đổi chỉ từ tập train.
        metrics = json.loads(checkpoint_path.with_name("metrics.json").read_text(encoding="utf-8"))
        meta = metrics["meta"]
        project = Path(__file__).resolve().parents[2]
        dataset = data_path or project / meta["data"]
        config = project / meta["config"]
        config_bytes = config.read_bytes()
        if hashlib.sha256(config_bytes).hexdigest() != meta.get("config_sha256"):
            raise ValueError("Cấu hình hiện tại không khớp run")
        if hashlib.sha256(dataset.read_bytes()).hexdigest() != meta.get("data_sha256"):
            raise ValueError("Dataset không khớp checksum của run")
        cfg = yaml.safe_load(config_bytes)
        rows, _ = dedup(load_dataset(dataset, limit=meta.get("limit")))
        split = temporal_group_split(rows, float(cfg.get("ratio1", 0.70)), float(cfg.get("ratio2", 0.15)))
        if (len(split.train), len(split.valid), len(split.test)) != (
                meta["n_train"], meta["n_valid"], meta["n_test"]):
            raise ValueError("Split hiện tại không khớp run")
        preprocessing = fit_preprocessing([row.url for row in split.train], bool(checkpoint["lex_dim"]))
        temperature = metrics["test"]["temperature"]
        threshold = metrics["test"]["threshold"]
    if len(preprocessing["vocab"]) != checkpoint["vocab_size"]:
        raise ValueError("Từ vựng không khớp checkpoint")
    normalize_root = normalize_root or checkpoint.get("root_path", False)
    kind = checkpoint["model_name"]
    if kind in ("mlp","tcn","tara","urlmlm"):
        from . import bench_models as bm
        import numpy as np
        model = bm.create(kind, checkpoint["vocab_size"])
        if kind == "tara":
            tree = bm.TailTrees.restore(checkpoint["tree"])
    else:
        model = build_model(kind, checkpoint["vocab_size"], checkpoint["lex_dim"],
                            checkpoint.get("variant", "full"))
    model.load_state_dict(checkpoint["model"])
    model.eval()

    @torch.inference_mode()
    def predict(urls: list[str]) -> list[dict]:
        if checkpoint.get("host_only",False):
            from .host_control import host_input
            urls = [host_input(u) for u in urls]
        if normalize_root:
            urls = [root_path(u) for u in urls]
        result = []
        for i in range(0, len(urls), 256):
            chars, features = encode_urls(urls[i:i + 256], checkpoint["max_len"], preprocessing)
            lexical = torch.from_numpy(features) if features is not None else None
            if kind in ("mlp","tara"):
                f = np.log1p(np.asarray([bm.numeric(u) for u in urls[i:i+256]], np.float32))
                info = checkpoint["numeric"]
                z = (f-np.array(info["mu"],np.float32))/np.array(info["sd"],np.float32)
                if kind == "mlp":
                    z = z.clip(-12,12)
                lexical = torch.from_numpy(np.column_stack([z,np.zeros_like(z)]))
            logits = model(torch.from_numpy(chars), lexical).double()
            if kind == "tara":
                logits = torch.from_numpy(bm.guarded(tree.score(f),logits.numpy(),checkpoint["scale"]))
            if "platt" in checkpoint:
                a,b = checkpoint["platt"]
                scores = torch.sigmoid(logits*a+b)
            else:
                scores = torch.sigmoid(logits.float()/temperature)
            for offset, score in enumerate(scores.tolist(), start=i + 1):
                result.append({"input": offset, "phishing_score": score, "threshold": threshold,
                               "classification": "phishing" if score >= threshold else "benign"})
        return result

    return predict


def main() -> None:
    project = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", type=Path, default=default_checkpoint(project))
    parser.add_argument("--data", type=Path, help="Dataset đúng phiên bản cho checkpoint cũ")
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--url", action="append", help="Có thể lặp lại nhiều lần")
    source.add_argument("--input", type=Path, help="Tệp UTF-8, mỗi dòng một URL")
    args = parser.parse_args()
    urls = args.url or args.input.read_text(encoding="utf-8-sig").splitlines()
    urls = [url.strip() for url in urls]
    try:
        if not urls:
            raise ValueError("Danh sách URL trống")
        for i, url in enumerate(urls, start=1):
            if not is_http_url(url):
                raise ValueError(f"Đầu vào {i} cần URL HTTP/HTTPS có hostname")
    except ValueError as error:
        parser.error(str(error))
    torch.set_num_threads(1)
    print(json.dumps(load_predictor(args.checkpoint, args.data, normalize_root=True)(urls), indent=2))


if __name__ == "__main__":
    main()
