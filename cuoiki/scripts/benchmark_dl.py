"""Ma trận cuối kỳ chạy offline. Từ root dùng run.bat bench-train."""
import os,sys
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
os.chdir(ROOT)
os.environ.setdefault("CUBLAS_WORKSPACE_CONFIG",":4096:8")
os.environ.setdefault("OMP_NUM_THREADS","1")
os.environ.setdefault("KMP_DUPLICATE_LIB_OK","TRUE")
sys.path.insert(0,str(ROOT/"src"))
if (ROOT/".runtime/torch-cu130/torch").exists() and "torch" not in sys.modules and "--cpu" not in sys.argv:
    sys.path.insert(0,str(ROOT/".runtime/torch-cu130"))
print("Loading installed runtime ...",flush=True)
import argparse,csv,json,gzip,io,hashlib,copy,time
from zipfile import ZipFile
from datetime import datetime,timezone
import torch
import numpy as np
from phishing_dl import data as D,metrics as M,bench_models as BM
from phishing_dl.train import set_seed
from phishing_dl.paper_eval import stamp
from phishing_dl.url_format import root_path,self_test

def digest(p):
    return hashlib.sha256(Path(p).read_bytes()).hexdigest()

def uid(value):
    return hashlib.sha256(value.encode("utf-8")).hexdigest()[:24]

def dump(path,obj):
    tmp=path.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj,ensure_ascii=False,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    tmp.replace(path)

def read(p):
    return json.loads(Path(p).read_text(encoding="utf-8-sig"))

def external(rows,limit):
    """Cùng phép lọc như external_eval, thêm tập tên miền Tranco dự phòng."""
    old={r.etld1 for r in rows}
    cutoff=max(stamp(r.time) for r in rows)
    folder=Path("data/external")
    paths=[folder/"phishtank.csv.gz",folder/"tranco.zip"]
    info=[{**read(str(p)+".source.json"),"sha256":digest(p)} for p in paths]
    prior=read("reports/external_metrics.json")
    assert [s["sha256"] for s in info]==[prior["sources"][k]["sha256"] for k in ("phish","benign")]
    fresh=[]
    with gzip.open(paths[0],"rt",encoding="utf-8-sig",newline="") as f:
        for r in csv.DictReader(f):
            if r["verified"].lower().strip()!="yes":continue
            try: t=stamp(r["verification_time"])
            except (ValueError,TypeError): continue
            url=r["url"].strip()
            d=D.etld1(url)
            if t>cutoff and d and d not in old and url.lower().startswith(("https://","http://")):
                fresh.append((t,url,d))
    ph,n=D.dedup([D.Sample(u,1,t.isoformat(),d,D.path_of(u),D.normalize_url(u)) for t,u,d in sorted(fresh)])
    seen=old|{r.etld1 for r in ph}
    benign,reserve=[],[]
    with ZipFile(paths[1]) as z:
        [entry]=[x for x in z.namelist() if x.endswith(".csv")]
        with z.open(entry) as f:
            for rank,host in csv.reader(io.TextIOWrapper(f,encoding="utf-8-sig")):
                host=host.strip().lower()
                url="https://"+host+"/"
                d=D.etld1(url)
                if not d or d in seen or D.host_of(url)!=host:continue
                seen.add(d)
                target=benign if int(rank)<=60000 else reserve
                target.append(D.Sample(url,0,info[1]["downloadedAt"],d,"/",D.normalize_url(url)))
                if len(reserve)>=limit:break
    if (len(ph),len(benign),len(reserve))!=(2021,7682,limit): raise ValueError("External sample changed")
    return ph+benign,reserve,{"snapshots":info,"phish_dedup":n,"cutoff":cutoff.isoformat(),"phish":len(ph),"benign":len(benign),"reserve":len(reserve)}

def temporal_parts(rows,one,two):
    # Giữ dòng cùng timestamp cùng phía và bỏ tên miền đã gặp theo thứ tự thời gian.
    def cut(f):
        k=int(len(rows)*f)
        while k<len(rows) and rows[k].time==rows[k-1].time:k+=1
        return k
    a,b=cut(one),cut(one+two)
    used=set()
    parts=[]
    for group in [rows[:a],rows[a:b],rows[b:]]:
        keep=[s for s in group if s.etld1 not in used]
        used.update(s.etld1 for s in keep)
        parts.append(keep)
    return parts

def prepare(cfg):
    self_test()
    p=Path("data/processed/dataset.csv")
    meta=read("data/processed/source_manifest.json")
    if digest(p)!=meta["checksums"]["sha256_dataset"]: raise ValueError("Data checksum changed")
    original=D.load_dataset(p)
    kept,removed=D.dedup(original)
    s=D.temporal_group_split(kept)
    assert (len(s.train),len(s.valid),len(s.test))==(71082,13968,14145)
    ext,reserve,info=external(original,cfg["reserve_benign"])
    sel,cal,lock=temporal_parts(s.valid,*cfg["validation"])
    groups=dict(train=s.train,select=sel,cal=cal,lock=lock,test=s.test,external=ext,reserve=reserve)
    seen=set()
    dates={}
    for name,rows in groups.items():
        domains={r.etld1 for r in rows}
        if seen&domains:raise RuntimeError("Domain leakage")
        seen.update(domains)
        dates[name]=[min(r.time for r in rows),max(r.time for r in rows)]
    for left,right in zip(["train","select","cal","lock","test"],["select","cal","lock","test","external"]):
        assert stamp(dates[left][1])<stamp(dates[right][0])
    # Các biến thể chỉ nằm trong tập train. Không thay đổi nhãn hay tập đánh giá.
    raw=[root_path(r.url) for r in s.train]
    aug=[(i,u[:-1]+cfg["benign_augmentation"][(i//cfg["augment_mod"])%len(cfg["benign_augmentation"])])
         for i,(r,u) in enumerate(zip(s.train,raw)) if not r.label and u.endswith("/") and i%cfg["augment_mod"]==0]
    aug_index=dict(aug)
    utrain=[u for i,u in enumerate(raw) for u in ([u,aug_index[i]] if i in aug_index else [u])]
    tr=[r for i,r in enumerate(s.train) for _ in range(1+int(i in aug_index))]
    groups["train"]=tr
    # Đối chứng giữ nguyên các hostname. Không dùng nhóm này để thay đổi ngưỡng.
    inputs={k:[root_path(r.url) for r in v] for k,v in groups.items() if k!="train"}
    inputs["train"]=utrain
    benign=[r for r in ext if r.label==0]
    inputs["slash"]=[root_path(r.url[:-1]) for r in benign]
    inputs["stress"]=[root_path(r.url[:-1]+cfg["stress_path"]) for r in benign]
    assert inputs["slash"]==inputs["external"][-len(benign):]
    prepared=D.fit_preprocessing(utrain,True)
    sets={}
    for k,u in inputs.items():
        print("Encoding",k,len(u),flush=True)
        c,x=D.encode_urls(u,cfg["max_len"],prepared)
        f=np.log1p(np.asarray([BM.numeric(t) for t in u],np.float32))
        if k=="train":
            mu=f.mean(0); sd=f.std(0).clip(min=1e-5)
        sets[k]=dict(c=c,x=x,f=f,y=np.array([r.label for r in groups[k]],np.float32) if k in groups else np.zeros(len(c),np.float32))
    for x in sets.values():
        x["z"]=np.column_stack([((x["f"]-mu)/sd).clip(-12,12),np.zeros_like(x["f"])])
        if not all(np.isfinite(v).all() for v in x.values()):raise RuntimeError("NaN")
    provenance={"source_manifest":meta,"data_sha256":digest(p),"external":info,"n_train":len(s.train),
       "n_valid":len(s.valid),"n_test":len(s.test),"dedup_removed":removed,"group_dropped":s.group_dropped,
       "valid_dropped":len(s.valid)-len(sel)-len(cal)-len(lock),"augmented":len(aug),"overlap":0,"periods":dates,
       "sets":{k:{"n":len(rs),"pos":sum(r.label for r in rs),"domains":len({r.etld1 for r in rs})} for k,rs in groups.items()}}
    print("Data checked",provenance["sets"],flush=True)
    return groups,sets,prepared,{"mu":mu.tolist(),"sd":sd.tolist()},provenance

def sigmoid(x):
    return 1/(1+np.exp(-np.clip(x,-60,60)))

def platt(raw,y):
    # Newton 2x2, hệ số dương để giữ thứ tự điểm.
    mu,sd=raw.mean(),max(raw.std(),1e-6)
    x=np.column_stack([(raw-mu)/sd,np.ones(len(raw))])
    v=np.array([1.,0.])
    for _ in range(35):
        p=sigmoid(x@v)
        delta=np.linalg.solve(x.T@(x*(p*(1-p))[:,None])+np.eye(2)*.01,x.T@(p-y)+.01*v)
        v-=np.clip(delta,-2,2)
        v[0]=max(v[0],1e-5)
        if abs(delta).max()<1e-8:break
    return [float(v[0]/sd),float(v[1]-mu*v[0]/sd)]

def evaluate(y,p,threshold):
    out=M.summarize(y,p,threshold)
    out["locked_fpr"]=out["fp"]/(out["tn"]+out["fp"])
    out["r_at_01fpr"]=M.recall_at_fpr(y,p,.001)
    return out

def export_predictions(path,rows,p,thr):
    with path.open("w",encoding="utf-8",newline="") as f:
        writer=csv.writer(f)
        writer.writerow(["id","domain","label","prob","decision"])
        for row,score in zip(rows,p,strict=True):
            writer.writerow([uid(row.url),uid(row.etld1),row.label,float(score),int(score>=thr)])

def safe_cut(rows,k):
    while k<len(rows) and rows[k].time==rows[k-1].time:k+=1
    return k

def tail_fit(rows,x,y,seed,frac):
    # Nhánh nguồn lấy phần đầu, nhánh đích lấy phần sau. Chỉ dùng dữ liệu train.
    a=safe_cut(rows,int(len(rows)*frac))
    src=np.arange(a)
    covered={r.etld1 for r in rows[:a]}
    tgt=np.array([i for i in range(a,len(rows)) if rows[i].etld1 not in covered])
    rs=[rows[i] for i in tgt]
    b=[0]+[safe_cut(rs,int(len(rs)*p)) for p in (.25,.5,.75)]+[len(rs)]
    hard=np.full(len(tgt),np.nan)
    for j in range(1,4):
        fit=tgt[:b[j]]
        prior={rows[i].etld1 for i in fit}
        held=[i for i in range(b[j],b[j+1]) if rs[i].etld1 not in prior]
        assert rows[fit[-1]].time<rs[held[0]].time
        tree=BM.TailTrees(seed+j,16,4).fit(x[fit],y[fit],np.ones(len(fit)))
        hard[held]=tree.score(x[tgt[held]])
    neg=np.where(np.isfinite(hard)&(y[tgt]==0))[0]
    take=neg[np.argsort(-hard[neg],kind="stable")[:max(1,int(.01*len(neg)))]]
    w=np.ones(len(tgt));w[take]=5
    tree=BM.TailTrees(seed).fit(x[tgt],y[tgt],w)
    return tree,src,tgt,{"source":len(src),"target":len(tgt),"oof_benign":len(neg),"weight_5":len(take)}
def train_one(name,seed,groups,sets,prep,norm,meta,cfg,device,out):
    set_seed(seed,deterministic=True)
    batch=cfg["batch_size"]
    def sync():
        if device.type=="cuda":torch.cuda.synchronize()
    gpu={}
    # Không chia sẻ bộ nhớ numpy của z trên CPU khi chuẩn hóa riêng TARA.
    for k,d in sets.items():
        feature=d["x"] if name=="hybrid" else d["z"]
        gpu[k]=(torch.as_tensor(d["c"],device=device),torch.tensor(feature,device=device),torch.as_tensor(d["y"],device=device))
    c,x,y=gpu["train"]
    all_idx=np.arange(len(y))
    def epoch(model,opt,idx,mlm=False):
        model.train()
        idx=torch.as_tensor(idx,device=device)
        labels=y[idx]
        pos=labels.sum()
        criterion=torch.nn.BCEWithLogitsLoss(pos_weight=(len(idx)-pos)/pos.clamp_min(1))
        order=idx[torch.randperm(len(idx),device=device)]
        total=torch.zeros((),device=device)
        for sel in order.split(batch):
            opt.zero_grad(set_to_none=True)
            if mlm:loss=model.pretrain(c[sel])
            else:loss=criterion(model(c[sel],x[sel]),y[sel])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(),5.0)
            opt.step()
            total+=loss.detach()*len(sel)
        return float(total.cpu())/len(idx)

    @torch.inference_mode()
    def net_score(net,k,start=0,count=None):
        net.eval()
        a,b,_=gpu[k]
        end=min(len(a),start+count) if count else len(a)
        return torch.cat([net(a[i:min(i+batch,end)],b[i:min(i+batch,end)]) for i in range(start,end,batch)]).double().cpu().numpy()

    def optimizer(net):
        return torch.optim.AdamW([p for p in net.parameters() if p.requires_grad],lr=cfg["lr"],weight_decay=cfg["weight_decay"])
    sync()
    started=time.perf_counter()
    net=BM.create(name,len(prep["vocab"])).to(device)
    aux={}
    fit_idx=all_idx
    tree=None
    if name=="tara":
        tree,src,fit_idx,info=tail_fit(groups["train"],sets["train"]["f"],sets["train"]["y"],seed,cfg["source_fraction"])
        aux.update(info)
        source=net.source.requires_grad_(True)
        # Tự chuẩn hóa lại riêng phần nguồn trước khi đóng băng.
        trainf=sets["train"]["f"]
        sm,ss=trainf[src].mean(0),trainf[src].std(0).clip(min=1e-5)
        tm,ts=trainf[fit_idx].mean(0),trainf[fit_idx].std(0).clip(min=1e-5)
        norm={"mu":tm.tolist(),"sd":ts.tolist()}
        for k,d in sets.items():
            gpu[k][1][:,:55]=torch.as_tensor((d["f"]-tm)/ts,device=device)
        src_tensor=torch.as_tensor(src,device=device)
        saved=x[src_tensor].clone()
        x[src_tensor,:55]=torch.as_tensor((trainf[src]-sm)/ss,device=device)
        opt=optimizer(source)
        aux["source_loss"]=[epoch(source,opt,src) for _ in range(3)]
        source.eval().requires_grad_(False)
        x[src_tensor]=saved
        net.source_mu.copy_(torch.as_tensor((sm-tm)/ts,device=device))
        net.source_sd.copy_(torch.as_tensor(ss/ts,device=device))
        select_tree=tree.score(sets["select"]["f"])
    if name=="urlmlm":
        aux["mlm_loss"]=epoch(net,optimizer(net),all_idx,mlm=True)
    opt=optimizer(net)
    best=-1.
    history=[]
    for ep in range(cfg["epochs"]):
        loss=epoch(net,opt,fit_idx)
        pred=net_score(net,"select")
        targets=sets["select"]["y"]
        scale=None
        if tree:
            neg=targets==0
            scale=[BM.tail_scale(select_tree[neg]),BM.tail_scale(pred[neg])]
            pred=BM.guarded(select_tree,pred,scale)
        score=M.average_precision(targets,pred)
        if not np.isfinite(loss+score):raise ValueError("Training diverged")
        history.append({"epoch":ep+1,"loss":loss,"selection_ap":score})
        print(name,seed,history[-1],flush=True)
        if score>best:
            best=score
            best_state=copy.deepcopy(net.state_dict())
            best_scale=scale
            best_epoch=ep+1
    net.load_state_dict(best_state)
    net.eval()
    sync()
    train_seconds=time.perf_counter()-started
    def score(k,start=0,count=None):
        n=net_score(net,k,start,count)
        if tree:
            t=tree.score(sets[k]["f"][start:start+count if count else None])
            return BM.guarded(t,n,best_scale)
        return n
    cal=score("cal")
    a,b=platt(cal,sets["cal"]["y"])
    def probs(k):
        return sigmoid(score(k)*a+b)
    lock=probs("lock")
    tau=M.threshold_at_fpr(sets["lock"]["y"],lock,cfg["fpr"])
    lock_result=evaluate(sets["lock"]["y"],lock,tau)
    if lock_result["locked_fpr"]>cfg["fpr"]:raise ValueError("Validation FPR")
    # Xác suất dùng ngưỡng đã khóa. Xếp hạng dùng cùng điểm đã hiệu chuẩn.
    out.mkdir(exist_ok=True,parents=True)
    obj={"model":{k:v.detach().cpu() for k,v in net.state_dict().items()},
         "model_name":name,"max_len":cfg["max_len"],"lex_dim":20 if name=="hybrid" else 0,"variant":"full",
         "vocab_size":len(prep["vocab"]),"preprocessing":prep,"numeric":norm,
         "threshold":float(tau),"platt":[a,b],"root_path":True,"temperature":1.,
         "tree":tree.state() if tree else None,"scale":best_scale}
    torch.save(obj,out/"model.pt")
    # Đo cả nhánh cây CPU nếu có, cùng máy, cùng cỡ lô, không tính khâu đọc file.
    score("test",0,batch)
    durations=[]
    for rep in range(5):
        sync()
        start=time.perf_counter()
        p=probs("test")
        sync()
        durations.append(time.perf_counter()-start)
    report=dict(meta={**meta,"model":name,"seed":seed,"best_epoch":best_epoch,
       "training_seconds":train_seconds,"inference_seconds":float(np.median(durations)),
       "inference_repeats":durations,"us_per_url":float(np.median(durations))*1e6/len(p),
       "model_bytes":(out/"model.pt").stat().st_size,"params":sum(t.numel() for t in net.parameters()),
       "checkpoint_sha256":digest(out/"model.pt"),"platt":[a,b],"threshold":float(tau)},
       history=history,aux=aux,lock=lock_result)
    for k in ["test","external"]:
        q=p if k=="test" else probs(k)
        if not np.isfinite(q).all():raise ValueError("Score NaN")
        report[k]=evaluate(sets[k]["y"],q,tau)
        export_predictions(out/(k+"_predictions.csv"),groups[k],q,tau)
        if k=="test":
            report["drift"]=M.drift_report(sets[k]["y"],q,[r.time for r in groups[k]],threshold=tau)
        else:
            neg=q[sets[k]["y"]==0]
            phish=q[sets[k]["y"]==1]
            report["paired_root"]={"n":len(neg)}
            for part in ("slash","stress","reserve"):
                r=probs(part)
                report[part]={"n":len(r),"fp":int((r>=tau).sum()),"fpr":float((r>=tau).mean())}
                if part=="slash":
                    report["paired_root"].update(flips=int(((r>=tau)!=(neg>=tau)).sum()),max_delta=float(abs(r-neg).max()))
                    if report["paired_root"]["flips"]:raise ValueError("Root slash invariant failed")
                if part=="reserve":
                    yy=np.r_[np.ones(len(phish)),np.zeros(len(r))]
                    report["secondary_control"]=evaluate(yy,np.r_[phish,r],tau)
    if name in ("hybrid","mlp","tcn","urlmlm","tara"):
        from phishing_dl.predict import load_predictor
        check=load_predictor(out/"model.pt")
        urls=[r.url for r in groups["test"][:32]]
        probs_cpu=np.array([r["phishing_score"] for r in check(urls)])
        report["cpu_check_max_abs"]=float(np.max(abs(probs_cpu-p[:32])))
        if not np.allclose(probs_cpu,p[:32],atol=2e-4):print("CHECK CPU",name,report["cpu_check_max_abs"],flush=True)
        examples=check(["https://example.org","https://example.org/"])
        assert examples[0]["phishing_score"]==examples[1]["phishing_score"]
    report["meta"]["predictions_sha256"]={k:digest(out/(k+"_predictions.csv")) for k in ("test","external")}
    dump(out/"metrics.json",report)
    print("SAVED",out,report["test"]["auprc"],report["external"]["locked_fpr"],flush=True)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--cpu",action="store_true")
    parser.add_argument("--model",choices=["hybrid","mlp","tcn","tara","urlmlm"])
    parser.add_argument("--seed",type=int)
    parser.add_argument("--resume",action="store_true")
    args=parser.parse_args()
    torch.set_num_threads(1)
    torch.backends.cudnn.benchmark=False
    torch.backends.mha.set_fastpath_enabled(False)
    if hasattr(torch.backends.cuda,"enable_flash_sdp"):
        torch.backends.cuda.enable_flash_sdp(False)
        torch.backends.cuda.enable_mem_efficient_sdp(False)
        torch.backends.cuda.enable_math_sdp(True)
        if hasattr(torch.backends.cuda,"enable_cudnn_sdp"):torch.backends.cuda.enable_cudnn_sdp(False)
    cfg=read("configs/bench.json")
    device=torch.device("cpu" if args.cpu else cfg["device"])
    if device.type=="cuda" and not torch.cuda.is_available():raise RuntimeError("CUDA unavailable. Use --cpu.")
    print("Runtime",torch.__version__,device,flush=True)
    groups,sets,prep,norm,meta=prepare(cfg)
    files=["scripts/benchmark_dl.py","src/phishing_dl/bench_models.py","src/phishing_dl/url_format.py","src/phishing_dl/metrics.py","src/phishing_dl/data.py","src/phishing_dl/models.py"]
    meta.update(config_sha256=digest("configs/bench.json"),config=cfg,code_sha256={k:digest(k) for k in files},
       started=datetime.now(timezone.utc).isoformat(),device=str(device),device_name=torch.cuda.get_device_name() if device.type=="cuda" else os.getenv("PROCESSOR_IDENTIFIER","CPU"),
       torch_version=str(torch.__version__),numpy_version=np.__version__)
    dump(Path("reports/bench_manifest.json"),meta)
    for seed in ([args.seed] if args.seed is not None else cfg["seeds"]):
        for name in ([args.model] if args.model else cfg["models"]):
            dest=Path("runs")/f"bench_{name}_s{seed}"
            if (dest/"metrics.json").exists():
                saved=read(dest/"metrics.json")["meta"]
                if args.resume and all(meta[k]==saved[k] for k in ["code_sha256","data_sha256","config_sha256","device","external"]) and saved["checkpoint_sha256"]==digest(dest/"model.pt") and all(digest(dest/(k+"_predictions.csv"))==v for k,v in saved["predictions_sha256"].items()):
                    print("Verified",dest,flush=True)
                    continue
                raise RuntimeError(f"Run exists: {dest}. Use --resume for matching results.")
            print("Starting",name,seed,flush=True)
            train_one(name,seed,groups,sets,prep,norm,meta,cfg,device,dest)
            if device.type=="cuda":torch.cuda.empty_cache()

if __name__=="__main__":
    main()
