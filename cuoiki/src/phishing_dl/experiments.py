"""Chạy cả ma trận trong một tiến trình Python để chỉ nạp PyTorch một lần."""
from __future__ import annotations

import argparse
import json
from pathlib import Path


def main() -> None:
    models = ("patch_transformer", "transformer", "hybrid", "bilstm", "cnn_bilstm", "charcnn", "lexical")
    parser = argparse.ArgumentParser()
    parser.add_argument("--models", nargs="+", choices=models, help="Chạy một nhóm mô hình trên ba seed")
    parser.add_argument("--seeds", nargs="+", type=int, choices=(42, 7, 123), default=(7, 123, 42))
    parser.add_argument("--device", choices=("cpu", "cuda"), default="cpu")
    args = parser.parse_args()
    seeds = dict.fromkeys(args.seeds)
    ablations = ("no_lexical", "no_attention", "kernel5", "focal")
    jobs = [
        (model, "full", seed, f"main_{model}_s{seed}")
        for model in (args.models or models) for seed in seeds
    ]
    if args.models is None:
        jobs += [
            ("hybrid", variant, seed, f"ablation_{variant}_s{seed}")
            for variant in ablations for seed in seeds
        ]
    train = None
    for index, (model, variant, seed, name) in enumerate(jobs, start=1):
        output = Path("runs") / name
        try:
            record = json.loads((output / "metrics.json").read_text(encoding="utf-8"))
        except (FileNotFoundError, json.JSONDecodeError):
            record = {}
        meta = record.get("meta", {})
        is_complete = (
            record.get("history") and meta.get("model") == model
            and meta.get("seed") == seed and meta.get("variant") == variant and meta.get("epochs_requested") == 3
            and (meta.get("device") != "cuda" or meta.get("deterministic_strict") is True)
            and (output / "model.pt").is_file() and (output / "test_predictions.csv").is_file()
        )
        if is_complete:
            print(f"[{index}/{len(jobs)}] Already complete: {name}", flush=True)
            continue
        # Chỉ nạp PyTorch khi gặp lượt cần huấn luyện.
        if train is None:
            print(f"[startup] Loading NumPy and PyTorch ({args.device}) for {name}. "
                  "The first Windows DLL load can take several minutes.", flush=True)
            from .train import main as train

        print(f"[{index}/{len(jobs)}] Starting: {name}", flush=True)
        train(["--config", "configs/base.yaml", "--model", model, "--variant", variant,
               "--seed", str(seed), "--epochs", "3", "--device", args.device, "--output", str(output)])


if __name__ == "__main__":
    main()
