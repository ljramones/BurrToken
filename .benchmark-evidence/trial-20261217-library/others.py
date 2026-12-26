"""Time the other tokenizers on the development documents with the kit's own programs. Usage: others.py REPEATS"""
import sys,subprocess,json
from pathlib import Path
T=Path(__file__).resolve().parent;K=T.parent/'kit-20261217t';sys.path.insert(0,str(K));sys.dont_write_bytecode=True
data=T/'data'
from verify import *
W={'4096-unseen':(512,12,128,600),'32768-unseen':(64,1,16,64)}
for w,a in W.items():
    for m in ('TUETOKEN','GIGATOKEN','HUGGINGFACE','NATIVE'):
        out=[]
        for _ in range(int(sys.argv[1])):
            c=[str(x) for x in command(m,'sample',w,*a)];c=[str(data) if x==str(K) else x for x in c]
            c=['OUT='+str(data) if x=='OUT='+str(K) else 'TMPDIR='+str(data/'external/tmp') if x.startswith('TMPDIR=') else x for x in c]
            p=subprocess.run(c,capture_output=True,text=True)
            if p.returncode:out.append(0);print([l for l in p.stderr.splitlines() if 'rror' in l][-2:]);break
            r=[json.loads(l) for l in p.stdout.splitlines() if l.startswith('{')];r=[x for x in r if x['kind']=='measure']
            out.append(sum(x['ns'] for x in r)/sum(x['n'] for x in r)/1000)
        print(w,m,[round(x,1) for x in out],flush=True)
