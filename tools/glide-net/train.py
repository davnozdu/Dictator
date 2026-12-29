#!/usr/bin/env python3
"""
train.py <steps> <batch> <width> <out.pt> [share of Latin swipes]

Trains GlideNet on what prepare.py made, on one GPU. Prints the loss and, for Russian, English and German swipes it
does not learn from, the loss and the share read right without any dictionary. export.py makes the file of the app.
"""
import sys,time,copy,torch,numpy as np,torch.nn as nn,torch.nn.functional as F
D='/content/d/'; steps,bs,d,out=int(sys.argv[1]),int(sys.argv[2]),int(sys.argv[3]),sys.argv[4]; mix=float(sys.argv[5]) if len(sys.argv)>5 else 0.; ne=int(bs*mix)
KS=((7,1),(7,2),(7,4),(7,8),(7,1),(7,2),(7,4),(7,1)); M=2; T=96; dev='cuda'
torch.backends.cuda.matmul.allow_tf32=True; torch.manual_seed(0)
z=np.load(D+'keys.npz'); P,A,W=[torch.from_numpy(z[k]).to(dev) for k in 'PMW']
class Block(nn.Module):
    def __init__(s,d,k,dil):
        super().__init__(); s.dw=nn.Conv1d(d,d,k,padding=dil*(k//2),dilation=dil,groups=d); s.n=nn.BatchNorm1d(d); s.p1=nn.Conv1d(d,d,1); s.p2=nn.Conv1d(d,d,1)
    def forward(s,x,m): return x+s.p2(F.relu(s.p1(s.n(s.dw(x)))))*m
class Net(nn.Module):
    def __init__(s,d):
        super().__init__(); s.inp=nn.Conv1d(13,d,3,padding=1); s.b=nn.ModuleList(Block(d,k,q) for k,q in KS); s.out=nn.Conv1d(d,1+M*5,1)
    def forward(s,xy,dt,n,P,A,W):
        B,T_,_=xy.shape; i=torch.arange(T_,device=xy.device)[None]; mask=i<n[:,None]; x=xy[...,0]; y=xy[...,1]
        dx=F.pad(x[:,1:]-x[:,:-1],(1,0)); dy=F.pad(y[:,1:]-y[:,:-1],(1,0)); last=i==n[:,None]-1
        nx=F.pad(dx[:,1:],(0,1)).masked_fill(last,0); ny=F.pad(dy[:,1:],(0,1)).masked_fill(last,0)
        d2=((xy[:,:,None]-P[:,None])**2).sum(-1).masked_fill(~A[:,None],1e4); q=d2.argmin(-1)
        near=torch.gather(P,1,q[...,None].expand(-1,-1,2))-xy
        lt=torch.log1p(dt)/3-1; ln=F.pad(lt[:,1:],(0,1)).masked_fill(last,0)
        f=torch.stack([x/W[:,None]-.5,y/3-.6,dx*4,dy*4,nx*4,ny*4,lt,ln,near[...,0],near[...,1],torch.clamp(i/8,max=1).expand(B,-1),torch.clamp((n[:,None]-1-i)/8,0,1),n[:,None].expand(-1,T_)/96.],1)
        m=mask[:,None].float(); h=s.inp(f*m)*m
        for b in s.b: h=b(h,m)
        o=s.out(F.relu(h)).transpose(1,2); q=o[...,1:].unflatten(-1,(M,5)); mu=xy[:,:,None]+q[...,1:3]; ls=torch.clamp(q[...,3:5],-2.5,2)
        e=(P[:,None,None]-mu[:,:,:,None])*torch.exp(-ls)[:,:,:,None]
        e=torch.logsumexp(q[...,0:1]-.5*(e**2).sum(-1)-ls.sum(-1,keepdim=True),2).masked_fill(~A[:,None],-1e4)
        return F.log_softmax(torch.cat([o[...,:1],e],-1).float(),-1)
def load(n):
    z=np.load(D+n+'.npz'); return {k:torch.from_numpy(z[k]).to(dev) for k in('f','n','lb','ln','g')}
R=load('tr_ru'); E=load('tr_en') if mix else None; V={k:load('va_'+k) for k in('ru','en','de')}
def get(D_,ix):
    f=D_['f'][ix].float(); return [f[...,:2]/512,f[...,2]/16,D_['n'][ix].long(),D_['lb'][ix].long(),D_['ln'][ix].long(),D_['g'][ix].long()]
def aug(xy,dt,n,p,w):
    B=len(n); r=lambda *s: torch.rand(*s,device=dev)
    xy=xy+(r(B,1,2)-.5)*torch.tensor([.3,.2],device=dev); dt=dt*torch.exp((r(B,1)-.5)*.7); fl=(r(B)<.25)[:,None]; w1=w[:,None]
    return torch.stack([torch.where(fl,w1-xy[...,0],xy[...,0]),xy[...,1]],-1),dt,torch.stack([torch.where(fl,w1-p[...,0],p[...,0]),p[...,1]],-1)
def ctc(lp,lb,n,ln): return F.ctc_loss(lp.transpose(0,1),lb+1,n,ln,reduction='none',zero_infinity=True)
net=Net(d).to(dev); ema=copy.deepcopy(net).eval(); print('params',sum(p.numel() for p in net.parameters()),'ru',len(R['n']),flush=True)
run=torch.compile(net); opt=torch.optim.AdamW(net.parameters(),1e-3,weight_decay=.01,fused=True); sch=torch.optim.lr_scheduler.OneCycleLR(opt,5e-3,steps,pct_start=.04)
def val():
    r=[]
    with torch.no_grad():
        for k,v in V.items():
            L=ok=c=0; N=min(len(v['n']),30000)
            for i in range(0,N,4096):
                ix=torch.arange(i,min(i+4096,N),device=dev); xy,dt,n,lb,ln,g=get(v,ix); lp=ema(xy,dt,n,P[g],A[g],W[g]); L+=ctc(lp,lb,n,ln).sum().item(); c+=len(ix)
                a=lp.argmax(-1); a=a.masked_fill(torch.arange(T,device=dev)[None]>=n[:,None],0); keep=(a>0)&(a!=F.pad(a[:,:-1],(1,0))); cnt=keep.sum(1); s=torch.zeros_like(a).scatter_add_(1,(keep.cumsum(1)-1).clamp(min=0),a*keep)[:,:lb.shape[1]]
                want=torch.where(torch.arange(lb.shape[1],device=dev)[None]<ln[:,None],lb+1,0); ok+=((cnt==ln)&(s==want).all(1)).sum().item()
            r.append(f'{k} {L/c:.3f}/{ok/c:.3f}')
    return ' '.join(r)
t0=time.time(); tot=torch.zeros((),device=dev)
for st in range(1,steps+1):
    a=get(R,torch.randint(len(R['n']),(bs-ne,),device=dev))
    if ne: a=[torch.cat(q) for q in zip(a,get(E,torch.randint(len(E['n']),(ne,),device=dev)))]
    xy,dt,n,lb,ln,g=a
    w=W[g]; xy,dt,p=aug(xy,dt,n,P[g],w)
    with torch.autocast('cuda',torch.bfloat16): lp=run(xy,dt,n,p,A[g],w)
    l=ctc(lp,lb,n,ln).mean(); opt.zero_grad(set_to_none=True); l.backward(); torch.nn.utils.clip_grad_norm_(net.parameters(),5.); opt.step(); sch.step(); tot+=l.detach()
    with torch.no_grad():
        k=min(.9995,st/(st+50)); torch._foreach_lerp_([q for q in ema.state_dict().values() if q.is_floating_point()],[q for q in net.state_dict().values() if q.is_floating_point()],1-k)
    if st in(200,1000) or st%4000==0 or st==steps:
        print(st,f'{time.time()-t0:.0f}s loss {tot.item()/st:.3f} | val {val()}',flush=True); torch.save({'ks':KS,'sd':ema.state_dict()},out)
