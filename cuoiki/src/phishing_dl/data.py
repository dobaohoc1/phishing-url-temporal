"""Data pipeline cho đồ án cuối kì: load, dedup, temporal group split, encode.

Không dùng pandas để tránh phụ thuộc nặng; chỉ csv + numpy.
"""
from __future__ import annotations

import csv
import math
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence
from urllib.parse import urlsplit

import numpy as np

# Public suffix 2 cấp phổ biến; đủ cho heuristic eTLD+1.
TWO_LEVEL = {
    "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "net.uk", "sch.uk", "ltd.uk", "plc.uk",
    "com.au", "net.au", "org.au", "edu.au", "gov.au", "id.au",
    "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz",
    "co.jp", "or.jp", "ne.jp", "ac.jp", "go.jp", "com.jp",
    "com.br", "net.br", "org.br", "gov.br",
    "com.mx", "com.ar", "com.co", "com.pe", "com.ve", "com.ec", "com.uy",
    "co.in", "net.in", "org.in", "gen.in", "firm.in", "gov.in",
    "co.za", "org.za", "net.za", "gov.za",
    "com.cn", "net.cn", "org.cn", "gov.cn", "com.tw", "com.hk", "com.sg", "com.my",
    "com.ph", "com.vn", "com.tr", "co.kr", "or.kr", "co.id", "co.th", "co.il",
    "com.pk", "com.sa", "com.eg", "com.ng", "com.gh", "com.ua", "com.pl", "com.ru",
    "co.ke", "co.tz", "co.ug", "co.zw", "com.bd", "com.np", "com.lk",
}

BRANDS = [
    "paypal", "apple", "google", "facebook", "amazon", "microsoft",
    "bank", "secure", "login", "verify",
]


def normalize_url(url: str) -> str:
    s = (url or "").strip().lower()
    if "#" in s:
        s = s.split("#", 1)[0]
    if len(s) > 1 and s.endswith("/"):
        s = s[:-1]
    return s


def host_of(url: str) -> str:
    try:
        return (urlsplit(url).hostname or "").lower()
    except ValueError:
        return ""


def path_of(url: str) -> str:
    try:
        return urlsplit(url).path or "/"
    except ValueError:
        return "/"


def etld1(url: str) -> str:
    host = host_of(url)
    if not host:
        return ""
    parts = host.split(".")
    if len(parts) < 2:
        return host
    last2 = ".".join(parts[-2:])
    if last2 in TWO_LEVEL and len(parts) >= 3:
        return ".".join(parts[-3:])
    return last2


def is_ip(host: str) -> bool:
    parts = host.split(".")
    if len(parts) != 4:
        return False
    try:
        return all(0 <= int(p) <= 255 for p in parts)
    except ValueError:
        return False


def entropy(s: str) -> float:
    if not s:
        return 0.0
    counts = np.zeros(256, dtype=np.int64)
    for ch in s:
        code = ord(ch)
        if code < 256:
            counts[code] += 1
    total = len(s)
    probs = counts[counts > 0] / total
    return float(-(probs * np.log2(probs)).sum())


def lexical_vector(url: str) -> list[float]:
    u = url.lower()
    host = host_of(url)
    path = path_of(url)
    n_digits = sum(ch.isdigit() for ch in u)

    def cnt(ch: str) -> int:
        return u.count(ch)

    brand = sum(1 for b in BRANDS if b in u)
    return [
        len(u), len(host), len(path),
        cnt("."), cnt("-"), cnt("_"), cnt("/"), cnt("?"), cnt("="), cnt("%"), cnt("@"),
        n_digits, n_digits / max(1, len(u)), entropy(u), host.count("."),
        1.0 if is_ip(host) else 0.0, 1.0 if ":" in host else 0.0,
        1.0 if "@" in u else 0.0, 1.0 if u.startswith("https") else 0.0, float(brand),
    ]


@dataclass(frozen=True)
class Sample:
    url: str
    label: int
    time: str
    etld1: str
    path: str
    url_norm: str


@dataclass
class Split:
    train: list[Sample]
    valid: list[Sample]
    test: list[Sample]
    dedup_removed: int
    group_dropped: int = 0


def load_dataset(path: str | Path, limit: int | None = None) -> list[Sample]:
    rows: list[Sample] = []
    with open(path, "r", encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for i, r in enumerate(reader):
            if limit is not None and i >= limit:
                break
            url = (r.get("url") or "").strip()
            label_s = (r.get("label") or "").strip()
            time = (r.get("verification_time") or "").strip()
            if not url or label_s not in {"0", "1"} or not time:
                continue
            rows.append(Sample(
                url=url,
                label=int(label_s),
                time=time,
                etld1=etld1(url),
                path=path_of(url),
                url_norm=normalize_url(url),
            ))
    return rows


def dedup(rows: Sequence[Sample]) -> tuple[list[Sample], int]:
    seen_url: set[str] = set()
    seen_dp: set[str] = set()
    out: list[Sample] = []
    for s in rows:
        dp = f"{s.etld1}|{s.path}"
        if s.url_norm in seen_url or dp in seen_dp:
            continue
        seen_url.add(s.url_norm)
        seen_dp.add(dp)
        out.append(s)
    return out, len(rows) - len(out)


def temporal_group_split(rows: Sequence[Sample], r1: float = 0.70, r2: float = 0.15) -> Split:
    """Sort theo thời gian, cắt 70/15/15, sau đó bảo đảm domain disjoint.

    Khác bản Java: giữ nguyên thứ tự thời gian bằng cách BỎ các sample ở split sau
    nếu domain đã xuất hiện ở split trước, thay vì đẩy sample tương lai về train.
    Như vậy train không chứa dữ liệu tương lai.
    """
    sorted_rows = sorted(rows, key=lambda s: s.time)
    n = len(sorted_rows)
    n1 = int(n * r1)
    n2 = int(n * (r1 + r2))
    # Giữ mọi bản ghi cùng timestamp ở một phía của mốc thời gian.
    while 0 < n1 < n and sorted_rows[n1 - 1].time == sorted_rows[n1].time:
        n1 += 1
    n2 = max(n1, n2)
    while 0 < n2 < n and sorted_rows[n2 - 1].time == sorted_rows[n2].time:
        n2 += 1
    train = list(sorted_rows[:n1])
    valid = list(sorted_rows[n1:n2])
    test = list(sorted_rows[n2:])

    train_dom = {s.etld1 for s in train}
    kept_valid = [s for s in valid if s.etld1 not in train_dom]
    dropped = len(valid) - len(kept_valid)
    valid = kept_valid

    valid_dom = {s.etld1 for s in valid}
    kept_test = [s for s in test if s.etld1 not in train_dom and s.etld1 not in valid_dom]
    dropped += len(test) - len(kept_test)
    test = kept_test

    train.sort(key=lambda s: s.time)
    valid.sort(key=lambda s: s.time)
    test.sort(key=lambda s: s.time)

    tr = {s.etld1 for s in train}
    va = {s.etld1 for s in valid}
    te = {s.etld1 for s in test}
    assert not (tr & va), "leakage train-valid"
    assert not (tr & te), "leakage train-test"
    assert not (va & te), "leakage valid-test"
    if not (train and valid and test):
        raise ValueError("Temporal split cần ba tập có dữ liệu")
    assert train[-1].time < valid[0].time and valid[-1].time < test[0].time
    return Split(train, valid, test, dedup_removed=0, group_dropped=dropped)


class CharVocab:
    def __init__(self) -> None:
        self.stoi: dict[str, int] = {"<pad>": 0, "<unk>": 1}

    @classmethod
    def fit(cls, urls: Iterable[str]) -> "CharVocab":
        v = cls()
        for u in urls:
            for ch in u.lower():
                if ch not in v.stoi:
                    v.stoi[ch] = len(v.stoi)
        return v

    def encode(self, urls: Sequence[str], max_len: int) -> np.ndarray:
        out = np.zeros((len(urls), max_len), dtype=np.int64)
        for i, u in enumerate(urls):
            for j, ch in enumerate(u.lower()[:max_len]):
                out[i, j] = self.stoi.get(ch, 1)
        return out


def build_lexical(urls: Sequence[str]) -> np.ndarray:
    return np.asarray([lexical_vector(u) for u in urls], dtype=np.float32)


def standardize_fit(x: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    mu = x.mean(axis=0)
    sd = x.std(axis=0) + 1e-9
    return mu.astype(np.float32), sd.astype(np.float32)


def standardize_apply(x: np.ndarray, mu: np.ndarray, sd: np.ndarray) -> np.ndarray:
    return ((x - mu) / sd).astype(np.float32)


def fit_preprocessing(urls: Sequence[str], use_lexical: bool) -> dict:
    vocab = CharVocab.fit(urls)
    mu, sd = standardize_fit(build_lexical(urls)) if use_lexical else (None, None)
    return {"vocab": vocab.stoi, "mean": mu.tolist() if mu is not None else None,
            "scale": sd.tolist() if sd is not None else None}


def encode_urls(urls: Sequence[str], max_len: int, preprocessing: dict):
    vocab = CharVocab()
    vocab.stoi = preprocessing["vocab"]
    lexical = None
    if preprocessing["mean"] is not None:
        mu = np.asarray(preprocessing["mean"], dtype=np.float32)
        sd = np.asarray(preprocessing["scale"], dtype=np.float32)
        lexical = standardize_apply(build_lexical(urls), mu, sd)
    return vocab.encode(urls, max_len), lexical


def prepare_arrays(
    split: Split,
    max_len: int = 200,
    use_lexical: bool = True,
    preprocessing: dict | None = None,
) -> dict[str, np.ndarray]:
    if preprocessing is None:
        preprocessing = fit_preprocessing([s.url for s in split.train], use_lexical)
    out: dict[str, np.ndarray] = {}
    for name, rows in (("train", split.train), ("valid", split.valid), ("test", split.test)):
        urls = [s.url for s in rows]
        chars, lexical = encode_urls(urls, max_len, preprocessing)
        out[f"x_char_{name}"] = chars
        out[f"y_{name}"] = np.asarray([s.label for s in rows], dtype=np.float32)
        out[f"time_{name}"] = np.asarray([s.time for s in rows], dtype=object)
        out[f"url_{name}"] = np.asarray(urls, dtype=object)
        if lexical is not None:
            out[f"x_lex_{name}"] = lexical
    out["vocab_size"] = np.asarray([len(preprocessing["vocab"])], dtype=np.int64)
    out["lex_dim"] = np.asarray([20 if use_lexical else 0], dtype=np.int64)
    return out


def print_split_stats(split: Split) -> None:
    for name, rows in (("train", split.train), ("valid", split.valid), ("test", split.test)):
        pos = sum(s.label for s in rows)
        print(f"[split] {name}: n={len(rows)} pos={pos} ({pos / max(1, len(rows)):.3f}) "
              f"domains={len({s.etld1 for s in rows})} "
              f"time={rows[0].time} -> {rows[-1].time}")
