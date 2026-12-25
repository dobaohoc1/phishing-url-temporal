"""Đọc yêu cầu JSON từ ứng dụng desktop và trả kết quả trên stdout."""
from __future__ import annotations

import json
import sys
from pathlib import Path

import os


def reply(**fields) -> None:
    print(json.dumps(fields, allow_nan=False), flush=True)


def classify(predict, request: dict) -> list[dict]:
    from .predict import is_http_url

    urls = request.get("urls") if isinstance(request, dict) else None
    if not isinstance(urls, list) or not 1 <= len(urls) <= 2000:
        raise ValueError("Mỗi lượt cần từ 1 đến 2.000 URL.")
    rows, valid, positions = [], [], []
    for number, raw in enumerate(urls, 1):
        url = raw.strip() if isinstance(raw, str) else ""
        row = {"input": number, "url": url}
        if len(url) > 8192:
            row["error"] = "URL dài quá 8.192 ký tự."
        elif not is_http_url(url):
            row["error"] = "Cần URL HTTP hoặc HTTPS có hostname."
        else:
            valid.append(url)
            positions.append(number - 1)
        rows.append(row)
    if valid:
        for index, prediction in zip(positions, predict(valid), strict=True):
            rows[index].update({key: value for key, value in prediction.items() if key != "input"})
    return rows


def main() -> None:
    def progress(stage):
        if os.environ.get("PHISH_DESKTOP_PROGRESS") == "1":
            reply(type="progress", stage=stage)

    try:
        progress("libraries")
        from .predict import default_checkpoint, load_predictor, torch
        checkpoint = default_checkpoint(Path(__file__).resolve().parents[2])
        progress("model")
        torch.set_num_threads(1)
        predict = load_predictor(checkpoint, normalize_root=True)
        progress("warmup")
        predict(["https://example.org/"])
    except Exception as error:
        reply(type="error", message=f"Không khởi động được Hybrid: {error}")
        return
    reply(type="ready", model=checkpoint.parent.name)
    for line in sys.stdin:
        try:
            reply(type="result", rows=classify(predict, json.loads(line)))
        except (ValueError, RuntimeError) as error:
            reply(type="error", message=str(error))


if __name__ == "__main__":
    main()
