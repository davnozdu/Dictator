# n.pt -> one flat file: "GLN1", d, blocks, nin, nout, then per block kernel,dilation; then float16 weights
import sys,struct,torch,numpy as np
sd=torch.load(sys.argv[1],map_location='cpu'); d=sd['inp.weight'].shape[0]; nin=sd['inp.weight'].shape[1]; nout=sd['out.weight'].shape[0]
nb=len({k.split('.')[1] for k in sd if k.startswith('b.')}); KS=((7,1),(7,2),(7,4),(7,1),(7,2),(7,4),(7,1),(7,1))[:nb]
out=[]; add=lambda a: out.append(np.asarray(a,np.float32).ravel())
add(sd['inp.weight'].permute(2,1,0)); add(sd['inp.bias'])               # tap,in,out
for i in range(nb):
    p=f'b.{i}.'; g=sd[p+'n.weight']/torch.sqrt(sd[p+'n.running_var']+1e-5); b=sd[p+'n.bias']-sd[p+'n.running_mean']*g
    add((sd[p+'dw.weight'][:,0]*g[:,None]).T); add(sd[p+'dw.bias']*g+b) # tap,ch
    for q in('p1','p2'): add(sd[p+q+'.weight'][:,:,0].T); add(sd[p+q+'.bias'])  # in,out
add(sd['out.weight'][:,:,0].T); add(sd['out.bias'])
w=np.concatenate(out); print('weights',len(w),'max',abs(w).max())
with open(sys.argv[2],'wb') as f:
    f.write(b'GLN1'+struct.pack('<4i',d,nb,nin,nout)); [f.write(struct.pack('<2i',*k)) for k in KS]; f.write(w.astype('<f2').tobytes())
