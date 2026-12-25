"""Gom metrics.json -> bảng so sánh + McNemar giữa các run."""
from __future__ import annotations

import argparse
import csv
import json
import sys
from pathlib import Path

import numpy as np

from .metrics import mcnemar


def read_pred(path: Path) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    y, p, t = [], [], []
    with open(path, "r", encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f):
            y.append(int(r["label"]))
            p.append(float(r["prob"]))
            t.append(r["verification_time"])
    return np.asarray(y), np.asarray(p), np.asarray(t)


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("--runs", default="runs")
    ap.add_argument("--out", default="reports/compare.md")
    args = ap.parse_args()

    root = Path(args.runs)
    runs = []
    for m in sorted(root.glob("*/metrics.json")):
        d = m.parent
        if "smoke" in d.name.lower():
            continue
        meta = json.loads(m.read_text(encoding="utf-8"))
        if int(meta.get("meta", {}).get("n_test", 0)) < 1000:
            continue
        pred = d / "test_predictions.csv"
        if pred.exists():
            runs.append((d.name, meta, pred))
    if not runs:
        print("no runs")
        return

    lines = ["# So sánh các run", "", "| Run | Model | Seed | AUROC | AUPRC | R@1%FPR | F1 | ECE | Brier | Params |", "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for name, meta, _ in runs:
        t = meta["test"]
        lines.append(
            f"| {name} | {meta['meta']['model']} | {meta['meta']['seed']} | "
            f"{t['auroc']:.4f} | {t['auprc']:.4f} | {t['r_at_1fpr']:.4f} | "
            f"{t['f1']:.4f} | {t['ece']:.4f} | {t['brier']:.4f} | {meta['meta']['params']} |"
        )

    # McNemar với run đầu tiên (hoặc run có AUPRC cao nhất)
    best = max(runs, key=lambda x: x[1]["test"]["auprc"])
    y0, p0, _ = read_pred(best[2])
    thr0 = best[1]["test"]["threshold"]
    pred0 = p0 >= thr0
    lines += ["", f"McNemar vs `{best[0]}` (threshold riêng từng run):", "",
              "| Run | b | c | p-value |", "|---|---:|---:|---:|"]
    for name, meta, pred_path in runs:
        if name == best[0]:
            continue
        y, p, _ = read_pred(pred_path)
        if len(y) != len(y0) or not np.array_equal(y, y0):
            lines.append(f"| {name} | - | - | test set khác, bỏ qua |")
            continue
        pred = p >= meta["test"]["threshold"]
        mc = mcnemar(y0, pred0, pred)
        lines.append(f"| {name} | {mc['b']} | {mc['c']} | {mc['p_value']:.4g} |")

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines))
    print(f"\n[saved] {out}")


if __name__ == "__main__":
    main()
