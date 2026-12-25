"""Phép thử bổ sung sau khi phát hiện độ nhạy với đường dẫn.
Chỉ giữ hostname (cùng tiền tố/đuôi cho mọi mẫu). Nhãn và phân hoạch giữ nguyên.
"""
import sys,os,json
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/"scripts"))
import benchmark_dl as B
from phishing_dl.host_control import host_input
from dataclasses import replace
from phishing_dl.predict import load_predictor
import numpy as np
import torch

def main():
    cfg=B.read("configs/bench.json")
    torch.set_num_threads(1)
    torch.backends.cudnn.benchmark=False
    torch.backends.mha.set_fastpath_enabled(False)
    groups,sets,_,norm,meta=B.prepare(cfg)
    original=B.D.load_dataset("data/processed/dataset.csv")
    groups["train"]=B.D.temporal_group_split(B.D.dedup(original)[0]).train
    # Mỗi bản ghi gốc một phiếu. Không thêm đường dẫn trong nhánh này.
    originals={k:[s.url for s in rows] for k,rows in groups.items()}
    benign=[s.url for s in groups["external"] if s.label==0]
    originals.update(slash=[u[:-1] for u in benign],stress=[u[:-1]+cfg["stress_path"] for u in benign])
    inputs={k:[host_input(u) for u in urls] for k,urls in originals.items()}
    assert inputs["stress"]==inputs["slash"]==inputs["external"][-len(benign):]
    prep=B.D.fit_preprocessing(inputs["train"],True)
    for k,v in inputs.items():
        sets[k]["c"],sets[k]["x"]=B.D.encode_urls(v,cfg["max_len"],prep)
        if k=="train":sets[k]["y"]=np.array([r.label for r in groups[k]],np.float32)
    meta["sets"]["train"]["n"]=len(groups["train"])
    meta["augmented"]=0
    meta.update(control="hostname only",config=cfg,config_sha256=B.digest("configs/bench.json"),device="cuda",
                device_name=torch.cuda.get_device_name(),torch_version=str(torch.__version__),
                code_sha256={p:B.digest(p) for p in ("scripts/bench_host.py","scripts/benchmark_dl.py","src/phishing_dl/url_format.py","src/phishing_dl/models.py","src/phishing_dl/host_control.py")})
    # Trong kiểm tra dự đoán nội bộ, sử dụng đúng đầu vào đã chiếu lên hostname.
    samples=dict(groups)
    samples["test"]=[replace(row,url=u) for row,u in zip(groups["test"],inputs["test"],strict=True)]
    for seed in cfg["seeds"]:
        dest=Path(f"runs/bench_host_s{seed}")
        if (dest/"metrics.json").exists():
            state=B.read(dest/"metrics.json")["meta"]
            assert state["checkpoint_sha256"]==B.digest(dest/"model.pt") and state["code_sha256"]==meta["code_sha256"] and state["config_sha256"]==meta["config_sha256"] and state["data_sha256"]==meta["data_sha256"]
            continue
        tmp=Path(f".build/host_stage_s{seed}")
        B.train_one("hybrid",seed,samples,sets,prep,norm,meta,cfg,torch.device("cuda"),tmp)
        obj=torch.load(tmp/"model.pt",map_location="cpu",weights_only=True)
        obj["host_only"]=True
        torch.save(obj,tmp/"model.pt")
        record=B.read(tmp/"metrics.json")
        rec=record["meta"]
        rec.update(checkpoint_sha256=B.digest(tmp/"model.pt"),model_bytes=(tmp/"model.pt").stat().st_size)
        # Khôi phục mã ghép cặp theo URL gốc để kiểm tra được giữa các mô hình.
        import csv
        with (tmp/"test_predictions.csv").open() as f: pred=[float(z["prob"]) for z in csv.DictReader(f)]
        B.export_predictions(tmp/"test_predictions.csv",groups["test"],pred,rec["threshold"])
        rec["predictions_sha256"]["test"]=B.digest(tmp/"test_predictions.csv")
        cpu=load_predictor(tmp/"model.pt")
        q=cpu(["https://example.org/","https://example.org/support/guide"])
        assert q[0]["phishing_score"]==q[1]["phishing_score"]
        B.dump(tmp/"metrics.json",record)
        tmp.rename(dest)
    print("Hostname control complete",flush=True)

if __name__=="__main__":main()
