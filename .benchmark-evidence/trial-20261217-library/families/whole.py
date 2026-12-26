import sys,os,json
sys.path.insert(0,os.path.dirname(__file__))
from fit import gguf
def load(p):
    if p.endswith('.json'):
        j=json.load(open(p));m=j['model'];toks={k:i for k,i in m['vocab'].items()}
        mer=[x if isinstance(x,str) else ' '.join(x) for x in m['merges']];ty={i:1 for i in toks.values()}
        for a in j['added_tokens']: ty[a['id']]=3
        return 'smollm2',toks,ty,mer
    d=gguf(p);t=d['ggml.tokens'];return os.path.basename(p)[10:-5],{s:i for i,s in enumerate(t)},dict(enumerate(d['ggml.token_type'])),d['ggml.merges']
for p in sys.argv[1:]:
    name,ids,ty,mer=load(p)
    rank={tuple(m.split(' ',1)):r for r,m in enumerate(mer)}
    bad=[];checked=0
    for s,i in ids.items():
        if ty.get(i)!=1 or len(s)<2: continue
        checked+=1
        parts=list(s)
        while len(parts)>1:
            best=None
            for k in range(len(parts)-1):
                r=rank.get((parts[k],parts[k+1]))
                if r is not None and (best is None or r<best[0]): best=(r,k)
            if best is None: break
            k=best[1];parts[k:k+2]=[parts[k]+parts[k+1]]
        if parts!=[s]: bad.append(s)
    print('%-10s normal tokens checked %7d, whole token differs from merging: %5d  e.g. %s'%(name,checked,len(bad),[b for b in bad[:6]]))
