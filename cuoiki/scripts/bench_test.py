"""Kiểm tra dữ liệu mô phỏng trước khi chạy thử nghiệm đầy đủ."""
import os,sys
from pathlib import Path
root=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(root/"scripts"))
from benchmark_dl import BM, M, np, torch, temporal_parts, D, platt, sigmoid,self_test,tail_fit
from phishing_dl.predict import is_http_url
from phishing_dl.desktop_worker import classify
torch.set_num_threads(1)
assert self_test()==10
assert not is_http_url("not an address")
assert len(BM.numeric('https://example.org/?q=a'))==55
y=np.array([1,0,0,1])
p=np.array([.6,.6,.1,.9])
assert M.recall_at_fpr(y,p,.01)==.5
assert M.threshold_at_fpr(y,p)==.9
a,b=platt(p,y)
assert a>0
assert np.isfinite(sigmoid(a*p+b)).all()
z=BM.guarded(np.array([0.,1.,2.]),np.array([99.,100.,-500.]),[[0,1],[0,1]])
assert z[0]<1 and z[1]==1 and z[2]==2
print('Input, threshold, guard OK')
for k in ('hybrid','tcn','mlp','urlmlm','tara'):
    model=BM.create(k,71)
    c=torch.arange(16*24).reshape(16,24)%70+1
    x=torch.zeros(16,20 if k=='hybrid' else 110)
    pred=model(c,x)
    assert pred.shape==(16,) and torch.isfinite(pred).all()
    if k=='urlmlm':assert torch.isfinite(model.pretrain(c))
    pred.mean().backward()
    print('forward/backward',k,flush=True)
    opt=torch.optim.AdamW(model.parameters(),lr=.001)
    opt.step()
rows=[D.Sample('',i%2,'%06d'%i,'d'+str(i),'/',str(i)) for i in range(800)]
x=np.random.default_rng(42).uniform(size=(800,55))
tree,src,tgt,info=tail_fit(rows,x,np.arange(800)%2,42,.25)
assert set(src).isdisjoint(tgt)
assert np.allclose(tree.score(x),BM.TailTrees.restore(tree.state()).score(x))
assert len(temporal_parts(rows,.45,.25)[0])==360
print('Tree serialization, temporal windows OK',info)

