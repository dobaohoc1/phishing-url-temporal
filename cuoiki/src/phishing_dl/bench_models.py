"""Các đối chứng chuyển sang dữ liệu PhishTank/Tranco. Không cần truy cập mạng."""
from __future__ import annotations
import re
from urllib.parse import urlsplit
import numpy as np
import torch
from torch import nn
from .data import lexical_vector
from .models import Hybrid, PositionalEncoding

def numeric(url):
    # 20 đặc trưng dự án + 35 đặc trưng có thể tính từ chuỗi. Không dùng nhãn, ID hay thời gian.
    x = lexical_vector(url)
    try:
        parsed = urlsplit(url.lower())
    except ValueError:
        parsed = urlsplit("")
    h, path, q = parsed.hostname or "", parsed.path or "/", parsed.query
    labels = h.split(".")
    x += [len(q), len(parsed.fragment), len(labels[-1]), max(map(len,labels)),
          sum(ch.isdigit() for ch in h), sum(ch.isdigit() for ch in path),
          h.count("-"), path.count("/"), path.count("."), path.count("-"),
          q.count("&"), q.count("="), len(set(h)), len(set(path)),len(set(url)),
          len(h)/max(len(url),1),len(path)/max(len(url),1),
          max(map(len,re.findall(r"[a-zA-Z]+",url)),default=0),
          max(map(len,re.findall(r"[0-9]+",url)),default=0),
          int(h.startswith("www.")), int(bool(parsed.username)),int(h.startswith("xn--"))]
    x += [url.count(ch) for ch in "#&+;~$!*(),[]"]
    assert len(x)==55 and all(np.isfinite(x))
    return x

class MLP(nn.Module):
    def __init__(self):
        super().__init__()
        self.net=nn.Sequential(nn.Linear(110,96),nn.SiLU(),nn.Dropout(.1),nn.Linear(96,96),nn.SiLU(),nn.Linear(96,1))
    def forward(self,c,x):
        return self.net(x).flatten()

class TemporalBlock(nn.Module):
    def __init__(self,d):
        super().__init__()
        self.f=nn.Sequential(*[layer for _ in range(2) for layer in
           (nn.ConstantPad1d((2*d,0),0.),nn.Conv1d(64,64,3,dilation=d),
            nn.BatchNorm1d(64),nn.ReLU(),nn.Dropout(.1))])
    def forward(self,x):
        return torch.relu(self.f(x)+x)

class TCN(nn.Module):
    def __init__(self,v):
        super().__init__()
        self.emb=nn.Embedding(v,64,padding_idx=0)
        self.stack=nn.Sequential(*[TemporalBlock(d) for d in (1,2,4,8)])
        self.att=nn.Linear(64,1)
        self.out=nn.Sequential(nn.Linear(64,64),nn.LayerNorm(64),nn.ReLU(),nn.Dropout(.2),nn.Linear(64,1))
    def forward(self,c,x):
        z=self.stack(self.emb(c).transpose(1,2)).transpose(1,2)
        a=torch.softmax(self.att(z).squeeze(-1).masked_fill(c==0,-1e8),dim=1)
        return self.out((a[...,None]*z).sum(1)).flatten()

class MaskedURL(nn.Module):
    """Transformer nhỏ học dự đoán ký tự bị che, sau đó tinh chỉnh phân loại."""
    def __init__(self,v):
        super().__init__()
        self.emb=nn.Embedding(v+1,48,padding_idx=0)
        self.pos=PositionalEncoding(48)
        layer=nn.TransformerEncoderLayer(48,4,96,.1,batch_first=True,norm_first=True,activation="gelu")
        self.encoder=nn.TransformerEncoder(layer,2,enable_nested_tensor=False)
        self.lm=nn.Linear(48,v)
        self.head=nn.Sequential(nn.LayerNorm(48),nn.Linear(48,1))
        self.mask=v
    def features(self,c):
        return self.encoder(self.pos(self.emb(c)),src_key_padding_mask=c==0)
    def pretrain(self,c):
        mask=(torch.rand(c.shape,device=c.device)<.15)&(c>0)
        z=self.features(c.masked_fill(mask,self.mask))
        # Tính NLL trên các vị trí được che, tránh kernel NLL 2D không tái lập trên CUDA.
        logp=self.lm(z).log_softmax(-1)
        nll=-logp.gather(2,c.unsqueeze(-1)).squeeze(-1)
        return (nll*mask).sum()/mask.sum().clamp_min(1)
    def forward(self,c,x):
        active=(c>0).unsqueeze(-1)
        return self.head((self.features(c)*active).sum(1)/active.sum(1).clamp_min(1)).flatten()

class SourceNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.proj=nn.Linear(110,64)
        self.gate=nn.Linear(110,64)
        self.norm=nn.LayerNorm(64)
        self.blocks=nn.ModuleList([nn.Sequential(nn.Linear(64,128),nn.SiLU(),nn.Dropout(.1),
                                     nn.Linear(128,64)) for _ in range(2)])
        self.norms=nn.ModuleList([nn.LayerNorm(64) for _ in range(2)])
        self.head=nn.Linear(64,1)
    def encode(self,x):
        z=self.norm(nn.functional.silu(self.proj(x))*self.gate(x).sigmoid())
        for block,norm in zip(self.blocks,self.norms):
            z=norm(z+block(z))
        return z
    def forward(self,c,x):
        return self.head(self.encode(x)).flatten()

class Context(nn.Module):
    def __init__(self,source):
        super().__init__()
        self.source=source.requires_grad_(False)
        self.token=nn.Parameter(torch.randn(55,16)*.03)
        self.missing=nn.Parameter(torch.randn(55,16)*.03)
        self.bias=nn.Parameter(torch.randn(55,16)*.03)
        self.cls=nn.Parameter(torch.randn(1,1,16)*.03)
        self.project=nn.Linear(64,16)
        self.encoder=nn.TransformerEncoderLayer(16,4,32,0.,activation="gelu",batch_first=True,norm_first=True)
        self.head=nn.Linear(16,1)
        self.register_buffer("source_mu",torch.zeros(55))
        self.register_buffer("source_sd",torch.ones(55))
    def forward(self,c,x):
        self.source.eval()
        z=x[:,:55,None]*self.token+x[:,55:,None]*self.missing+self.bias
        s=self.project(self.source.encode(torch.cat([(x[:,:55]-self.source_mu)/self.source_sd,x[:,55:]],1)))
        seq=torch.cat([self.cls.expand(len(x),-1,-1),s.unsqueeze(1),z],1)
        return self.head(self.encoder(seq)[:,0,:]).flatten()

# Cây đối xứng tăng cường gradient cho hàm mất mát logistic. Không phải thư viện CatBoost.
class TailTrees:
    def __init__(self,seed,n=64,depth=5):
        self.seed,self.n,self.depth=seed,n,depth
        self.trees=[]
    def discretize(self,x):
        return np.stack([np.searchsorted(t,x[:,j],side="right") for j,t in enumerate(self.cuts)])
    def fit(self,x,y,w):
        rng=np.random.default_rng(self.seed)
        self.cuts=np.quantile(x,np.arange(1,32)/32,axis=0).T
        z=self.discretize(x)
        margin=np.zeros(len(x))
        for _ in range(self.n):
            p=1/(1+np.exp(-margin))
            g,h=(y-p)*w,p*(1-p)*w
            leaf=np.zeros(len(x),dtype=np.int32)
            splits=[]
            for level in range(self.depth):
                best=(-1,None,None)
                base=leaf*32
                for j in rng.choice(x.shape[1],size=10,replace=False):
                    key=base+z[j]
                    def bins(val):
                        return np.bincount(key,weights=val,minlength=32<<level).reshape(-1,32).cumsum(1)
                    a,b=bins(g),bins(h)
                    gain=(a*a/(b+8)+(a[:,-1:]-a)**2/(b[:,-1:]-b+8)).sum(0)[:-1]
                    k=int(gain.argmax())
                    if gain[k]>best[0]: best=(gain[k],int(j),k)
                _,j,k=best
                splits.append((j,k))
                leaf=2*leaf+(z[j]>k)
            update=.10*np.bincount(leaf,weights=g,minlength=1<<self.depth)/(8+np.bincount(leaf,weights=h,minlength=1<<self.depth))
            margin+=update[leaf]
            self.trees.append((splits,update))
        return self
    def score(self,x):
        z=self.discretize(x)
        out=np.zeros(len(x))
        for splits,update in self.trees:
            leaf=np.zeros(len(x),dtype=np.int32)
            for j,k in splits:leaf=2*leaf+(z[j]>k)
            out+=update[leaf]
        return out
    def state(self):
        return {"cuts":self.cuts.tolist(),"trees":[(s,v.tolist()) for s,v in self.trees]}
    @staticmethod
    def restore(state):
        t=TailTrees(42)
        t.cuts=np.array(state["cuts"])
        t.trees=[(s,np.array(v)) for s,v in state["trees"]]
        return t

def tail_scale(x):
    low,high=np.quantile(x,[.95,.995])
    return [float(low),float(max(high-low,.001))]
def guarded(t,n,scale):
    h=(t-scale[0][0])/scale[0][1]
    q=(n-scale[1][0])/scale[1][1]
    return np.where(h>=1,h,-np.expm1(-np.arcsinh((h+q)/2)))

def create(name,v):
    if name=="hybrid":return Hybrid(v,lex_dim=20)
    if name=="tcn":return TCN(v)
    if name=="urlmlm":return MaskedURL(v)
    if name=="mlp":return MLP()
    if name=="tara":return Context(SourceNet())
    raise ValueError(name)
