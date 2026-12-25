"""Đánh giá checkpoint đã khóa trên snapshot PhishTank và Tranco mới."""
from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import io
import json
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

from .predict import load_predictor
from . import metrics
from .data import etld1, host_of, load_dataset, normalize_url, path_of
from .paper_eval import load_dates, stamp

import numpy as np
import torch


def source_metadata(path: Path, terms: str) -> dict:
    meta = json.loads(path.with_name(path.name + ".source.json").read_text(encoding="utf-8"))
    meta["terms"] = terms
    meta["sha256"] = hashlib.sha256(path.read_bytes()).hexdigest()
    return meta


def main() -> None:
    project = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshots", type=Path, default=project / "data/external")
    parser.add_argument("--registration-cache", type=Path, help="CSV ngày đăng ký có sẵn, không truy vấn mạng")
    parser.add_argument("--omit-benign-root-slash", action="store_true", help="Đối chứng độ nhạy với cách viết URL gốc")
    args = parser.parse_args()
    phish_path = args.snapshots / "phishtank.csv.gz"
    benign_path = args.snapshots / "tranco.zip"
    sources = {
        "phish": source_metadata(phish_path, "https://phishtank.org/developer_info.php"),
        "benign": source_metadata(benign_path, "https://tranco-list.eu/"),
    }
    original = load_dataset(project / "data/processed/dataset.csv")
    # Chặn domain từ toàn bộ snapshot gốc, gồm cả dòng trước dedup.
    excluded = {row.etld1 for row in original}
    cutoff = max(stamp(row.time) for row in original)
    fresh = []
    counts = Counter()
    with gzip.open(phish_path, "rt", encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if not {"url", "verified", "verification_time"}.issubset(reader.fieldnames or []):
            raise ValueError("Schema PhishTank không khớp")
        for row in reader:
            counts["feedRows"] += 1
            if row["verified"].strip().lower() != "yes":
                continue
            try:
                time = stamp(row["verification_time"])
            except (TypeError, ValueError):
                counts["invalidTime"] += 1
                continue
            if time <= cutoff:
                continue
            counts["afterCutoff"] += 1
            url = row["url"].strip()
            domain = etld1(url)
            if not domain or not url.lower().startswith(("https://", "http://")):
                counts["invalidUrl"] += 1
                continue
            if domain in excluded:
                counts["oldDomains"] += 1
                continue
            fresh.append((time, url, domain))
    fresh.sort()
    phish = []
    seen_urls, seen_paths = set(), set()
    for time, url, domain in fresh:
        norm, pair = normalize_url(url), (domain, path_of(url))
        if norm in seen_urls or pair in seen_paths:
            counts["duplicates"] += 1
            continue
        seen_urls.add(norm)
        seen_paths.add(pair)
        phish.append((time, url, domain))
    if not phish:
        raise ValueError("Snapshot không có URL xác minh sau cutoff ở domain chưa gặp")
    excluded.update(domain for _, _, domain in phish)
    benign: list[tuple[str, str]] = []
    with ZipFile(benign_path) as archive:
        members = [name for name in archive.namelist() if name.endswith(".csv")]
        if len(members) != 1:
            raise ValueError("ZIP Tranco phải chứa một CSV")
        with archive.open(members[0]) as data, io.TextIOWrapper(data, encoding="utf-8-sig") as stream:
            for rank, host in csv.reader(stream):
                if int(rank) > 60000:
                    break
                host = host.strip().lower()
                suffix = "" if args.omit_benign_root_slash else "/"
                url = "https://" + host + suffix
                domain = etld1(url)
                if not domain or domain in excluded or host_of(url) != host:
                    continue
                excluded.add(domain)
                benign.append((url, domain))
    if not benign:
        raise ValueError("Tập đối chứng Tranco không có domain chưa gặp")

    age_report = None
    recent = None
    if args.registration_cache:
        dates = load_dates(args.registration_cache, "registered_at")
        ages = np.asarray([(time - dates[domain]).total_seconds() / 86400 if domain in dates else -1
                           for time, _, domain in phish])
        recent = (0 <= ages) & (ages <= 30)
        age_report = {"definition": "Registration-to-verification age in [0, 30] days",
                      "cacheSha256": hashlib.sha256(args.registration_cache.read_bytes()).hexdigest(),
                      "phishingUrlsWithUsableAge": int((ages >= 0).sum()),
                      "recentPhishingUrls": int(recent.sum())}
    torch.set_num_threads(1)
    urls = [url for _, url, _ in phish] + [url for url, _ in benign]
    y = np.r_[np.ones(len(phish)), np.zeros(len(benign))]
    reports = {}
    for model in ("hybrid", "patch_transformer"):
        runs = []
        for seed in (42, 7, 123):
            checkpoint = project / f"runs/main_{model}_s{seed}/model.pt"
            predict = load_predictor(checkpoint)
            result = predict(urls)
            probabilities = np.asarray([item["phishing_score"] for item in result], dtype=np.float64)
            threshold = result[0]["threshold"]
            report = metrics.summarize(y, probabilities, threshold)
            report["lockedFpr"] = report["fp"] / (report["fp"] + report["tn"])
            if recent is not None and recent.any():
                report["lockedRecallRecentRegisteredPhish"] = float(
                    (probabilities[:len(phish)][recent] >= threshold).mean())
            runs.append({"seed": seed, "checkpointSha256": hashlib.sha256(checkpoint.read_bytes()).hexdigest(),
                         "metrics": report})
            print(model, seed, "AUPRC", round(report["auprc"], 4), flush=True)
        reports[model] = runs
    output = {
        "sources": sources, "cutoff": cutoff.isoformat(), "counts": dict(counts),
        "phish": {"urls": len(phish), "domains": len({row[2] for row in phish}),
                  "start": phish[0][0].isoformat(), "end": phish[-1][0].isoformat()},
        "benign": {"urls": len(benign), "domains": len(benign), "timeBasis": "Tranco snapshot date",
                   "rootTrailingSlash": not args.omit_benign_root_slash},
        "overlapWithOriginal": 0, "overlapAcrossClasses": 0,
        "runs": reports, "usesRegistrationDates": age_report is not None, "registration": age_report,
    }
    name = "external_no_root_slash.json" if args.omit_benign_root_slash else "external_metrics.json"
    (project / "reports" / name).write_text(json.dumps(output, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
