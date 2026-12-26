import sys,os,struct,json
sys.path.insert(0,os.path.dirname(__file__))
from fit import gguf
bs=list(range(33,127))+list(range(161,173))+list(range(174,256));cs=bs[:];n=0
for b in range(256):
    if b not in bs: bs.append(b);cs.append(256+n);n+=1
BYTE=dict(zip(bs,map(chr,cs)))
valid=[b for b in range(256) if b<0x80 or 0xc2<=b<=0xf4 or 0x80<=b<0xc0]
for p in sys.argv[1:]:
    d=gguf(p);toks=d.get('ggml.tokens',[]);ty=d.get('ggml.token_type') or [];mer=d.get('ggml.merges') or []
    ids={t:i for i,t in enumerate(toks)}
    last=-1;bad=0
    for m in mer:
        a,_,b=m.partition(' ');t=ids.get(a+b,-1)
        if t<last: bad+=1
        last=max(last,t)
    from collections import Counter
    model=d.get('ggml.model');missing=''
    if model=='gpt2': missing=sum(1 for b in valid if BYTE[b] not in ids)
    elif model in('llama','gemma4'): missing=sum(1 for b in range(256) if '<0x%02X>'%b not in ids)
    sc=d.get('ggml.scores');
    fl={k[5:]:v for k,v in d.items() if k.startswith('ggml.') and not isinstance(v,(list,)) and k not in('ggml.model','ggml.pre')}
    print('%-30s %-7s %-16s %7d merges=%-6d disorder=%-4s nobyte=%-3s types=%s %s'%(os.path.basename(p)[10:-5],model,d.get('ggml.pre'),len(toks),len(mer),bad,missing,dict(sorted(Counter(ty).items())),{k:v for k,v in fl.items() if 'token_id' not in k}))
