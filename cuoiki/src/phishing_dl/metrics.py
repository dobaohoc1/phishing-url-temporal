"""Metric thuần numpy: AUROC, AUPRC, R@1%FPR, calibration, CI, McNemar."""
from __future__ import annotations

import math
from typing import Callable, Sequence

import numpy as np


def roc_curve(y: np.ndarray, p: np.ndarray) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    y = np.asarray(y).astype(np.int64)
    p = np.asarray(p, dtype=np.float64)
    order = np.argsort(-p, kind="mergesort")
    y = y[order]
    p = p[order]
    P = max(1, int(y.sum()))
    N = max(1, int(len(y) - y.sum()))
    tp = np.cumsum(y == 1)
    fp = np.cumsum(y == 0)
    ends = np.r_[p[1:] != p[:-1], True] if len(p) else np.zeros(0, dtype=bool)
    tpr = tp[ends] / P
    fpr = fp[ends] / N
    thr = np.concatenate([[np.inf], p[ends]])
    return np.concatenate([[0.0], fpr]), np.concatenate([[0.0], tpr]), thr


def roc_auc(y: np.ndarray, p: np.ndarray) -> float:
    fpr, tpr, _ = roc_curve(y, p)
    return float(np.trapezoid(tpr, fpr))


def average_precision(y: np.ndarray, p: np.ndarray) -> float:
    y = np.asarray(y).astype(np.int64)
    p = np.asarray(p, dtype=np.float64)
    order = np.argsort(-p, kind="mergesort")
    y = y[order]
    if not len(y):
        return 0.0
    p = p[order]
    ends = np.flatnonzero(np.r_[p[1:] != p[:-1], True])
    tp = np.cumsum(y == 1)[ends]
    recall = np.r_[0.0, tp / max(1, int(y.sum()))]
    return float(np.sum((tp / (ends + 1)) * np.diff(recall)))


def recall_at_fpr(y: np.ndarray, p: np.ndarray, target: float = 0.01) -> float:
    fpr, tpr, _ = roc_curve(y, p)
    idx = np.searchsorted(fpr, target, side="right") - 1
    return float(tpr[idx])


def threshold_at_fpr(y: np.ndarray, p: np.ndarray, target: float = 0.01) -> float:
    fpr, _, thr = roc_curve(y, p)
    idx = np.searchsorted(fpr, target, side="right") - 1
    if idx == 0:
        return float(np.nextafter(np.max(np.asarray(p, dtype=np.float64)), np.inf))
    return float(thr[idx])


def confusion(y: np.ndarray, p: np.ndarray, threshold: float) -> dict[str, int]:
    pred = np.asarray(p) >= threshold
    y = np.asarray(y).astype(bool)
    tp = int(np.sum(pred & y))
    fp = int(np.sum(pred & ~y))
    fn = int(np.sum(~pred & y))
    tn = int(np.sum(~pred & ~y))
    return {"tp": tp, "fp": fp, "fn": fn, "tn": tn}


def classification_metrics(y: np.ndarray, p: np.ndarray, threshold: float) -> dict[str, float]:
    c = confusion(y, p, threshold)
    tp, fp, fn, tn = c["tp"], c["fp"], c["fn"], c["tn"]
    precision = tp / max(1, tp + fp)
    recall = tp / max(1, tp + fn)
    f1 = 2 * precision * recall / max(1e-12, precision + recall)
    acc = (tp + tn) / max(1, tp + fp + fn + tn)
    denom = math.sqrt(max(1, (tp + fp) * (tp + fn) * (tn + fp) * (tn + fn)))
    mcc = (tp * tn - fp * fn) / denom if denom else 0.0
    return {
        "threshold": float(threshold),
        "accuracy": float(acc),
        "precision": float(precision),
        "recall": float(recall),
        "f1": float(f1),
        "mcc": float(mcc),
        **{k: float(v) for k, v in c.items()},
    }


def brier(y: np.ndarray, p: np.ndarray) -> float:
    return float(np.mean((np.asarray(p) - np.asarray(y)) ** 2))


def ece(y: np.ndarray, p: np.ndarray, n_bins: int = 15) -> float:
    y = np.asarray(y, dtype=np.float64)
    p = np.asarray(p, dtype=np.float64)
    bins = np.linspace(0.0, 1.0, n_bins + 1)
    idx = np.digitize(p, bins[1:-1])
    total = len(y)
    e = 0.0
    for b in range(n_bins):
        mask = idx == b
        if not np.any(mask):
            continue
        conf = p[mask].mean()
        acc = y[mask].mean()
        e += (mask.sum() / total) * abs(conf - acc)
    return float(e)


def log_loss(y: np.ndarray, p: np.ndarray, eps: float = 1e-7) -> float:
    y = np.asarray(y, dtype=np.float64)
    p = np.clip(np.asarray(p, dtype=np.float64), eps, 1.0 - eps)
    return float(-(y * np.log(p) + (1 - y) * np.log(1 - p)).mean())


def fit_temperature(logits: np.ndarray, y: np.ndarray, lo: float = 0.1, hi: float = 5.0, step: float = 0.02) -> float:
    """Grid-search temperature trên validation để giảm NLL (không dùng test)."""
    logits = np.asarray(logits, dtype=np.float64)
    best_t = 1.0
    best_loss = float("inf")
    for t in np.arange(lo, hi + 1e-9, step):
        p = 1.0 / (1.0 + np.exp(-logits / t))
        loss = log_loss(y, p)
        if loss < best_loss:
            best_loss = loss
            best_t = float(t)
    return best_t


def bootstrap_ci(
    y: np.ndarray,
    p: np.ndarray,
    metric_fn: Callable[[np.ndarray, np.ndarray], float],
    n_boot: int = 1000,
    seed: int = 42,
    alpha: float = 0.05,
) -> tuple[float, float]:
    y = np.asarray(y)
    p = np.asarray(p)
    rng = np.random.default_rng(seed)
    vals = []
    n = len(y)
    for _ in range(n_boot):
        idx = rng.integers(0, n, n)
        yy = y[idx]
        if yy.min() == yy.max():
            continue
        vals.append(metric_fn(yy, p[idx]))
    if not vals:
        return (float("nan"), float("nan"))
    return (float(np.percentile(vals, 100 * alpha / 2)),
            float(np.percentile(vals, 100 * (1 - alpha / 2))))


def mcnemar(y: np.ndarray, pred_a: np.ndarray, pred_b: np.ndarray) -> dict[str, float]:
    y = np.asarray(y).astype(bool)
    a = np.asarray(pred_a).astype(bool)
    b = np.asarray(pred_b).astype(bool)
    ca = a == y
    cb = b == y
    n01 = int(np.sum(ca & ~cb))  # a đúng, b sai
    n10 = int(np.sum(~ca & cb))  # a sai, b đúng
    if n01 + n10 == 0:
        return {"b": n01, "c": n10, "stat": 0.0, "p_value": 1.0}
    stat = (abs(n01 - n10) - 1) ** 2 / (n01 + n10)
    p_value = math.erfc(math.sqrt(stat / 2.0))
    return {"b": n01, "c": n10, "stat": float(stat), "p_value": float(p_value)}


def drift_report(
    y: np.ndarray,
    p: np.ndarray,
    times: Sequence[str],
    n_buckets: int = 3,
    threshold: float | None = None,
) -> list[dict[str, float | str]]:
    order = np.argsort(np.asarray(times, dtype=object), kind="mergesort")
    y = np.asarray(y)[order]
    p = np.asarray(p)[order]
    t = np.asarray(times, dtype=object)[order]
    n = len(y)
    b = n // n_buckets
    out: list[dict[str, float | str]] = []
    for i in range(n_buckets):
        lo = i * b
        hi = (i + 1) * b if i < n_buckets - 1 else n
        yy = y[lo:hi]
        pp = p[lo:hi]
        item: dict[str, float | str] = {
            "bucket": str(i),
            "start": str(t[lo]),
            "end": str(t[hi - 1]),
            "n": int(hi - lo),
            "pos_rate": float(yy.mean()) if len(yy) else 0.0,
            "auroc": roc_auc(yy, pp) if len(set(yy.tolist())) > 1 else float("nan"),
            "auprc": average_precision(yy, pp),
            "r_at_1fpr": recall_at_fpr(yy, pp, 0.01),
        }
        if threshold is not None:
            item["f1"] = classification_metrics(yy, pp, threshold)["f1"]
        out.append(item)
    return out


def summarize(y: np.ndarray, p: np.ndarray, threshold: float) -> dict[str, float]:
    return {
        "auroc": roc_auc(y, p),
        "auprc": average_precision(y, p),
        "r_at_1fpr": recall_at_fpr(y, p, 0.01),
        "brier": brier(y, p),
        "ece": ece(y, p),
        **classification_metrics(y, p, threshold),
    }
