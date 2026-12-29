import re,sys,glob,statistics as st
for label in sys.argv[1:]:
    v=[]
    for f in sorted(glob.glob(f'build/start-time/log_{label}_*.txt')):
        t0=t1=None
        for l in open(f,errors='replace'):
            p=l.split()
            if not p or not re.match(r'^\d+\.\d+$',p[0]): continue
            if t0 is None and 'Start proc' in l and 'dictator' in l: t0=float(p[0])
            if t0 and t1 is None and 'InputMethod}' in l and 'to HAS_DRAWN' in l: t1=float(p[0])
        v.append(round((t1-t0)*1000) if t0 and t1 else None)
    ok=[x for x in v if x is not None]
    print(label,'process start -> keyboard drawn, ms:',v,'median',st.median(ok) if ok else None)
