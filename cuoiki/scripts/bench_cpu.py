"""Đo từ chuỗi URL tới nhãn trên cùng CPU, gồm tiền xử lý và chạy mạng. Không đo thời gian mở GUI."""
import os, sys, json, time, argparse, csv, hashlib
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
os.chdir(ROOT)
sys.path.insert(0,str(ROOT/"src"))
os.environ.setdefault("OMP_NUM_THREADS","1")
os.environ.setdefault("KMP_DUPLICATE_LIB_OK","TRUE")
if (ROOT/".runtime/torch-cu130/torch").exists():
    sys.path.insert(0,str(ROOT/".runtime/torch-cu130"))
import torch,numpy as np
from phishing_dl.predict import load_predictor
from phishing_dl.desktop_worker import classify
from phishing_dl.url_format import self_test
from phishing_dl.data import load_dataset,temporal_group_split,dedup

def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"))

def measure(fn,items,reps):
    fn(items)
    ms=[]
    for _ in range(reps):
        t=time.perf_counter_ns()
        fn(items)
        ms.append((time.perf_counter_ns()-t)/1e6)
    return {"p50_ms":float(np.median(ms)),"p95_ms":float(np.quantile(ms,.95)),"times_ms":ms}

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("--wait",action="store_true")
    args=ap.parse_args()
    torch.set_num_threads(1)
    torch.backends.mha.set_fastpath_enabled(False)
    checks=self_test()
    print("runtime",torch.__version__,flush=True)
    config=read("configs/bench.json")
    rows=temporal_group_split(dedup(load_dataset("data/processed/dataset.csv"))[0]).test
    urls=[r.url for r in rows[:256]]
    assert len(urls)==256
    results={}
    deadline=time.monotonic()+5400
    for seed in config["seeds"]:
        for name in config["models"]:
            folder=Path(f"runs/bench_{name}_s{seed}")
            while args.wait and not (folder/"metrics.json").is_file() and time.monotonic()<deadline:
                time.sleep(5)
            report=read(folder/"metrics.json")
            sha=hashlib.sha256((folder/"model.pt").read_bytes()).hexdigest()
            if sha!=report["meta"]["checkpoint_sha256"]:raise ValueError("Checkpoint changed")
            predictor=load_predictor(folder/"model.pt")
            with (folder/"test_predictions.csv").open() as f:
                saved=list(csv.DictReader(f))[:256]
            assert all(hashlib.sha256(url.encode()).hexdigest()[:24]==row["id"] for url,row in zip(urls,saved,strict=True))
            out=predictor(urls)
            diff=max(abs(s["phishing_score"]-float(v["prob"])) for s,v in zip(out,saved,strict=True))
            mismatches=sum((s["classification"]=="phishing")!=bool(int(v["decision"])) for s,v in zip(out,saved,strict=True))
            test=classify(predictor,{"urls":["https://example.org","https://example.org/","invalid"]})
            assert test[0]["phishing_score"]==test[1]["phishing_score"] and "error" in test[-1]
            result=dict(checkpoint_sha256=sha,single=measure(predictor,urls[:1],31),batch256=measure(predictor,urls,9),
                        cpu_max_error=diff,decision_changes=mismatches)
            results[folder.name]=result
            print(folder.name,"CPU",result["single"]["p50_ms"],result["batch256"]["p50_ms"],"delta",diff,mismatches,flush=True)
    report={"cpu":os.environ.get("PROCESSOR_IDENTIFIER","CPU"),"torch":str(torch.__version__),"threads":torch.get_num_threads(),
            "source":"strict test, first 256 in temporal order","checks":checks,"results":results}
    Path("reports/bench_cpu.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
if __name__=="__main__":main()

