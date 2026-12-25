"""Đối chiếu tyag020 với dự đoán test ngoài mẫu, dùng dữ liệu cục bộ."""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
from datetime import datetime, timezone
from pathlib import Path
from statistics import mean, median

import yaml

from .data import dedup, etld1, load_dataset, temporal_group_split


DAY = 86400
PAPER_START = datetime(2023, 7, 5, tzinfo=timezone.utc)
PAPER_END = datetime(2024, 5, 24, tzinfo=timezone.utc)
MODELS = ("hybrid", "patch_transformer")
SEEDS = (42, 7, 123)
CHANNELS = ("vt_engine", "gsb_api", "gsb_transparency", "gsb_via_vt")


def stamp(value: str) -> datetime:
    parsed = datetime.fromisoformat(value)
    if parsed.tzinfo is None:
        raise ValueError("Timestamp thiếu offset")
    return parsed.astimezone(timezone.utc)


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def csv_rows(path: Path, *columns: str):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if not set(columns).issubset(reader.fieldnames or []):
            raise ValueError(f"{path.name}: cần các cột {', '.join(columns)}")
        for row in reader:
            if any(row[column] is None for column in columns):
                raise ValueError(f"{path.name}: thiếu giá trị ở dòng {reader.line_num}")
            yield row


def domain_key(value: str) -> str:
    domain = value.strip().lower()
    if not domain or etld1("https://" + domain) != domain:
        raise ValueError("Cache cần domain chuẩn hóa theo cùng heuristic eTLD+1")
    return domain


def load_dates(path: Path | None, column: str) -> dict[str, datetime]:
    dates: dict[str, set[datetime]] = {}
    if path is not None:
        for row in csv_rows(path, "domain", column):
            dates.setdefault(domain_key(row["domain"]), set()).add(stamp(row[column].strip()))
    return {domain: next(iter(values)) for domain, values in dates.items() if len(values) == 1}


def read_provider(path: Path | None, first: dict[str, datetime], valid_end: datetime):
    # Ảnh chụp sau validation và muộn nhất tại thời điểm đánh giá domain.
    latest = {channel: {} for channel in CHANNELS}
    if path is not None:
        for row in csv_rows(path, "domain", "channel", "observed_at", "status"):
            domain = domain_key(row["domain"])
            channel, status = row["channel"].strip(), row["status"].strip()
            if channel not in latest or status not in {"flagged", "clean", "partly_unsafe", "unavailable"}:
                raise ValueError("Kênh hoặc trạng thái nhà cung cấp không hợp lệ")
            observed = stamp(row["observed_at"].strip())
            if domain not in first or not valid_end < observed <= first[domain]:
                continue
            previous = latest[channel].get(domain)
            if previous is None or observed > previous[0]:
                latest[channel][domain] = observed, {status}
            elif observed == previous[0]:
                previous[1].add(status)
    return {channel: {domain: next(iter(statuses)) if len(statuses) == 1 else "conflict"
                      for domain, (_, statuses) in records.items()}
            for channel, records in latest.items()}


def describe(values: dict[str, float]) -> dict:
    return {"domains": len(values), "meanDays": mean(values.values()) if values else None,
            "medianDays": median(values.values()) if values else None}


def fraction(count: int, total: int) -> float | None:
    return count / total if total else None


def model_recall(flags: dict[str, bool], domains) -> dict:
    hits = sum(flags[domain] for domain in domains)
    return {"domains": len(domains), "detected": hits, "recall": fraction(hits, len(domains))}


def paired_provider(flags: dict[str, bool], statuses: dict[str, str]) -> dict:
    paired = {domain: status == "flagged" for domain, status in statuses.items()
              if status in {"flagged", "clean"}}
    return {
        "model": model_recall(flags, paired),
        "provider": model_recall(paired, paired),
        "bothDetected": sum(flags[d] and hit for d, hit in paired.items()),
        "modelOnly": sum(flags[d] and not hit for d, hit in paired.items()),
        "providerOnly": sum(not flags[d] and hit for d, hit in paired.items()),
        "neither": sum(not flags[d] and not hit for d, hit in paired.items()),
    }


def evaluate(project: Path, args: argparse.Namespace) -> dict:
    data_path = project / "data/processed/dataset.csv"
    config_path = project / "configs/base.yaml"
    data_hash, config_hash = sha256(data_path), sha256(config_path)
    rows, _ = dedup(load_dataset(data_path))
    cfg = yaml.safe_load(config_path.read_bytes())
    split = temporal_group_split(rows, float(cfg.get("ratio1", 0.70)), float(cfg.get("ratio2", 0.15)))
    train = {row.etld1 for row in split.train}
    valid = {row.etld1 for row in split.valid}
    test = {row.etld1 for row in split.test}
    train_end = max(stamp(row.time) for row in split.train)
    valid_start = min(stamp(row.time) for row in split.valid)
    valid_end = max(stamp(row.time) for row in split.valid)
    test_start = min(stamp(row.time) for row in split.test)
    if train & valid or train & test or valid & test or not (train_end < valid_start <= valid_end < test_start):
        raise ValueError("Split vi phạm thứ tự thời gian hoặc trùng domain")

    expected = [(row.url, row.label, row.time) for row in split.test]
    # Mỗi domain dùng URL phishing đầu tiên; URL xử lý hòa theo thứ tự chuỗi.
    first_rows = {}
    for index, row in enumerate(split.test):
        if row.label == 1:
            key = stamp(row.time), row.url, index
            first_rows[row.etld1] = min(first_rows.get(row.etld1, key), key)
    first = {domain: key[0] for domain, key in first_rows.items()}

    cda = load_dates(args.cda, "detected_at")
    registration = load_dates(args.registration_cache, "registered_at")
    pdns = load_dates(args.pdns, "last_resolved_at")
    cda_window = {d: t for d, t in cda.items() if PAPER_START <= t < PAPER_END}
    cda_match = {d for d in first if d in cda_window and valid_end < cda_window[d] <= first[d]}
    ages = {d: (t - registration[d]).total_seconds() / DAY for d, t in first.items()
            if d in registration and registration[d] <= t}
    lifetime = {d: (pdns[d] - detected).total_seconds() / DAY for d, detected in cda_window.items()
                if d in pdns and detected <= pdns[d]}
    groups = {
        "allPhishing": set(first),
        "phishTankInPaperWindow": {d for d, t in first.items() if PAPER_START <= t < PAPER_END},
        "cdaEligible": cda_match,
        "registrationAge0To30Days": {d for d, age in ages.items() if age <= 30},
        "registrationAgeOver30Days": {d for d, age in ages.items() if age > 30},
        "pdnsLifetimeAtMost1Day": {d for d in cda_match if d in lifetime and lifetime[d] <= 1},
        "pdnsLifetimeOver1Day": {d for d in cda_match if d in lifetime and lifetime[d] > 1},
    }
    provider = read_provider(args.provider_cache, first, valid_end)
    results = []
    for model in MODELS:
        for seed in SEEDS:
            run = project / f"runs/main_{model}_s{seed}"
            recorded = json.loads((run / "metrics.json").read_text(encoding="utf-8"))
            meta = recorded["meta"]
            if (meta["data_sha256"], meta["config_sha256"], meta["model"], meta["seed"], meta["n_test"]) != (
                    data_hash, config_hash, model, seed, len(expected)):
                raise ValueError(f"Metadata không khớp với split: {run.name}")
            path = run / "test_predictions.csv"
            prediction = list(csv_rows(path, "url", "label", "verification_time", "prob"))
            if [(r["url"], int(r["label"]), r["verification_time"]) for r in prediction] != expected:
                raise ValueError(f"Dự đoán không khớp từng dòng test: {run.name}")
            scores = [float(r["prob"]) for r in prediction]
            threshold = float(recorded["test"]["threshold"])
            if math.isnan(threshold) or any(not 0 <= score <= 1 for score in scores):
                raise ValueError(f"Điểm dự đoán không hợp lệ: {run.name}")
            flags = {d: scores[key[2]] >= threshold for d, key in first_rows.items()}
            results.append({"model": model, "seed": seed, "predictionsSha256": sha256(path),
                            "validationThreshold": threshold if math.isfinite(threshold) else None,
                            "domainRecall": {name: model_recall(flags, group) for name, group in groups.items()},
                            "pairedProviderRecall": {channel: paired_provider(flags, values)
                                                     for channel, values in provider.items()}})

    status_labels = ("flagged", "clean", "partly_unsafe", "unavailable", "conflict")
    paths = {"cda": args.cda, "registration": args.registration_cache, "pdns": args.pdns,
             "providers": args.provider_cache}
    return {
        "dataSha256": data_hash, "configSha256": config_hash,
        "paperReference": {
            "doi": "10.1093/cybsec/tyag020",
            "cdaStartInclusive": PAPER_START.isoformat(), "cdaEndExclusive": PAPER_END.isoformat(),
            "cdaDomains": 15126, "lifetimeDomains": 14112,
            "lifetimeMeanDays": 8.6, "lifetimeMedianDays": 1,
            "vtFlagged": 12206, "gsbApiFlagged": 3012,
        },
        "test": {"urls": len(expected), "phishingDomains": len(first), "crossSplitDomainOverlap": 0,
                 "validationEnd": valid_end.isoformat(), "start": test_start.isoformat(),
                 "end": max(stamp(row.time) for row in split.test).isoformat()},
        "cacheSha256": {name: sha256(path) if path is not None else None for name, path in paths.items()},
        "cda": {"domainsInPaperWindow": len(cda_window),
                "overlapWithPhishingTest": len(cda_window.keys() & first.keys()),
                "eligibleTestDomains": len(cda_match)},
        "registrationAgeAtFirstTestVerification": describe(ages),
        "pdnsObservedLifetimeInCda": describe(lifetime),
        "providerCoverage": {channel: {
            "noEligibleRecord": len(first) - len(values),
            **{status: sum(value == status for value in values.values()) for status in status_labels},
        } for channel, values in provider.items()},
        "runs": results,
    }


def main() -> None:
    project = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cda", type=Path)
    parser.add_argument("--registration-cache", type=Path)
    parser.add_argument("--pdns", type=Path)
    parser.add_argument("--provider-cache", type=Path)
    parser.add_argument("--output", type=Path, default=project / "reports/paper_model_eval.json")
    args = parser.parse_args()
    result = evaluate(project, args)
    args.output.write_text(json.dumps(result, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    print(f"{len(result['runs'])} runs / {result['test']['urls']} test URLs / {args.output}")


if __name__ == "__main__":
    main()
