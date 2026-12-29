#!/usr/bin/env python3
"""
prepare.py [latin]

Downloads the open swipes and cuts them into frames a quarter of a key apart, in units of a key, for train.py.
Made for a Colab machine: everything goes to /content/d.

  Russian  NeuroSwipe, Yandex Cup 2023 (no licence stated)
  Latin    futo-org/swipe.futo.org; without the argument only the sets that the training is checked on
"""
import os,sys,json,subprocess,unicodedata,numpy as np
from multiprocessing import Pool
D='/content/d/'; os.makedirs(D,exist_ok=True)
try: import orjson
except ImportError: subprocess.run([sys.executable,'-m','pip','install','-q','orjson'],check=True); import orjson
G='https://drive.usercontent.google.com/download?export=download&confirm=t&id='; H='https://huggingface.co/datasets/futo-org/swipe.futo.org/resolve/main/'
URL={'ru_train.jsonl':G+'1Jp-hiTE00xJy_mXCujnVk72mzjDvafxK','ru_valid.jsonl':G+'1ybwmFoI2vmkcjidD9u2gBSYSiF4SUoKV','ru_grids.json':G+'1KRqfYyRY5IESTBu4iWw9UuysQ-JCZeZB',
 'en_dev.jsonl':H+'dev.jsonl','s5.jsonl':H+'swipe-5/swipe5.jsonl'}
LATIN='latin' in sys.argv[1:]
if LATIN: URL.update({'en_train.jsonl':H+'train.jsonl','s3.jsonl':H+'swipe-3/swipe3.jsonl','s4.jsonl':H+'swipe-4/swipe4.jsonl'})
FL=['qwerty','azerty','german','qwertz','spanish','lithuanian_qwerty','dvorak','clearflow','kasroz']
for l in FL: URL[f'l_{l}.json']=H+f'swipe-5/layouts/{l}.json'
T=96; MAXL=24; K=48
def fetch():
    ps=[(n,subprocess.Popen(['curl','-sL','--fail','--retry','3','-o',D+n,u])) for n,u in URL.items() if not os.path.exists(D+n)]
    for n,p in ps: assert p.wait()==0,n
    print({n:os.path.getsize(D+n)//1000000 for n in URL if n.endswith('l')},flush=True)
def grids():
    out={}
    for n,g in json.load(open(D+'ru_grids.json')).items():
        k={}
        for q in g['keys']:
            l=q.get('label')
            if l and len(l)==1 and l.isalpha(): h=q['hitbox']; k[l]=(h['x']+h['w']/2,h['y']+h['h']/2,h['w'],h['h'])
        w=float(np.median([v[2] for v in k.values()])); h=float(np.median([v[3] for v in k.values()]))
        out['ru_'+n]=({c:(v[0]/w,v[1]/h) for c,v in k.items()},w,h,0.0,1080/w)
    for n in FL:
        q=json.load(open(D+f'l_{n}.json'))['keys']; w=2*float(np.median([x['rx'] for x in q])); h=2*float(np.median([x['ry'] for x in q]))
        out[n]=({x['letter']:(x['cx']/w,x['cy']/h+.1) for x in q if len(x['letter'])==1 and x['letter'].isalpha()},w,h,.1,1/w)
    return out
GR=None
def init():
    global GR,NAMES,IDX
    GR=grids(); NAMES=list(GR); IDX={n:{c:i for i,c in enumerate(GR[n][0])} for n in NAMES}
def label(word,ix):
    out=[]
    for c in word.lower():
        if c not in ix: c={'ё':'е','ъ':'ь','ß':'s','ł':'l'}.get(c) or unicodedata.normalize('NFD',c)[0]
        if c not in ix:
            if c.isalnum(): return None
            continue
        i=ix[c]
        if not out or out[-1]!=i: out.append(i)
    return out if 2<=len(out)<=MAXL else None
def frames(x,y,t):
    d=np.hypot(np.diff(x),np.diff(y)); s=np.r_[0,np.cumsum(d)]; L=s[-1]
    if L<0.3: return None
    keep=np.r_[True,d>0]; s=s[keep]; x=x[keep]; y=y[keep]; t=t[keep]
    n=min(T,max(4,int(L/0.25)+1)); q=np.linspace(0,L,n)
    tt=np.interp(q,s,t); return np.interp(q,s,x),np.interp(q,s,y),np.diff(tt,prepend=tt[0]),n
def work(a):
    kind,lines=a; F=[];N=[];LB=[];LN=[];GI=[]
    for l in lines:
        try:
            r=orjson.loads(l)
            if kind=='ru':
                c=r['curve']; g='ru_'+c['grid_name']; x=np.array(c['x'],np.float64); y=np.array(c['y'],np.float64); t=np.array(c['t'],np.float64)
            else:
                g=r.get('layout','qwerty')
                if r.get('dual_finger') or r.get('distance',0)>90 or r.get('potentially_invalid_sentence'): continue
                p=r['data']; x=np.array([q['x'] for q in p],np.float64); y=np.array([q['y'] for q in p],np.float64); t=np.array([q['t'] for q in p],np.float64); t-=t[0]
            if g not in GR or len(x)<3 or not len(x)==len(y)==len(t): continue
            _,w,h,o,_=GR[g]; lb=label(r['word'],IDX[g])
            if lb is None: continue
            f=frames(x/w,y/h+o,t)
            if f is None or f[3]<len(lb)+1: continue
        except (KeyError,ValueError,TypeError): continue
        X,Y,dt,n=f; b=np.zeros((T,3),np.int16); b[:n,0]=np.clip(X*512,-32000,32000); b[:n,1]=np.clip(Y*512,-32000,32000); b[:n,2]=np.clip(dt*16,0,32000)
        F.append(b);N.append(n);z=np.zeros(MAXL,np.uint8);z[:len(lb)]=lb;LB.append(z);LN.append(len(lb));GI.append(NAMES.index(g))
    return (np.stack(F),np.array(N,np.uint8),np.stack(LB),np.array(LN,np.uint8),np.array(GI,np.uint8)) if F else None
def chunks(kind,fs):
    for f in fs:
        b=[]
        for l in open(D+f,'rb'):
            b.append(l)
            if len(b)==10000: yield kind,b; b=[]
        if b: yield kind,b
def build(name,kind,fs,only=None,drop=None):
    R=[]
    with Pool(os.cpu_count(),init) as p:
        for r in p.imap(work,chunks(kind,fs),4):
            if r is None: continue
            m=np.ones(len(r[1]),bool)
            if only: m&=np.isin(r[4],only)
            if drop: m&=~np.isin(r[4],drop)
            if m.any(): R.append([a[m] for a in r])
    A=[np.concatenate([r[i] for r in R]) for i in range(5)]; np.savez(D+name+'.npz',f=A[0],n=A[1],lb=A[2],ln=A[3],g=A[4]); print(name,len(A[1]),np.bincount(A[4],minlength=11),flush=True)
def main():
    fetch(); init(); print(NAMES,flush=True)
    P=np.zeros((len(NAMES),K,2),np.float32); M=np.zeros((len(NAMES),K),bool); W=np.zeros(len(NAMES),np.float32)
    for i,n in enumerate(NAMES):
        for j,(c,v) in enumerate(GR[n][0].items()): P[i,j]=v; M[i,j]=True
        W[i]=GR[n][4]
    np.savez(D+'keys.npz',P=P,M=M,W=W)
    held=[NAMES.index('german'),NAMES.index('qwertz')]
    build('va_ru','ru',['ru_valid.jsonl']); build('va_de','en',['s5.jsonl'],only=held); build('va_en','en',['en_dev.jsonl'])
    build('tr_ru','ru',['ru_train.jsonl'])
    if LATIN: build('tr_en','en',['en_train.jsonl','s3.jsonl','s4.jsonl','s5.jsonl'],drop=held)
if __name__=='__main__': main()
