from pairs import *
from prepare import dump,sha
from pathlib import Path
import csv,os,sys,struct,json
from collections import defaultdict

def safe():
    if os.getenv("X15_MARKER") and os.path.lexists(os.environ["X15_MARKER"]):sys.exit("HOLD")
    if os.getenv("X15_GUARD"):
        import runpy
        runpy.run_path(os.environ["X15_GUARD"])['check']()

def read(p):
    with open(p) as f:return list(csv.DictReader(f))
def load(doc):
    raw=Path('private/trace',doc).read_bytes()
    data=struct.unpack('>%di'%(len(raw)//4),raw)
    assert data[1]==-1
    pieces=[]; j=1
    while j<len(data):
        n=data[j];j+=1
        key=data[j:j+abs(n)]
        assert len(key)==abs(n) and n!=0
        pieces.append(key if n>0 else (-1-key[0],))
        j+=abs(n)
    assert len(pieces)==data[0]
    return pieces
def vocab():
    raw=Path('private/vocab').read_bytes(); j=i=0; table={}
    while j<len(raw):
        n,=struct.unpack_from('>I',raw,j); j+=4
        if n:table[i]=raw[j:j+n]
        i+=1;j+=n
    return table
def design():
    return read('package/data.csv')
def base(pieces):
    n=sum(map(len,pieces));c=sum(p[0]<0 for p in pieces)
    return dict(N=n,P=len(pieces)-c,C=c,ceiling=n-len(pieces))
def check_control(pieces,m):
    raw=[]; flat=[];before=[];after=[]
    for p in pieces:
        if p[0]<0:
            before.append((len(raw),p[0]));after.append((len(flat),p[0]))
        raw.extend(p)
        for s in m.symbols(p):flat.extend(s)
    assert raw==flat and before==after
def ratio(a,b):return round(a/b,10) if b else 'NA'
def train(info):
    w=Counter(); docs=0;counts=Counter()
    for r in design():
        if r['split']!='fit':continue
        assert r['cohort']=='grouped'
        p=load(r['doc']); w.update(weights(p)); docs+=1;counts.update(base(p))
    logs=[]
    for strict in (0,1):
        safe()
        m=Model(w,'D',info if strict else None)
        for k in GRID:
            m.advance(k)
            logs.append(dict(strict=strict,K=k,docs=docs,**counts,**m.stats(info),
                dictionary_bytes=37+8*len(m.rules) if m.rules else 0))
        Path('private/rules'+str(strict)).write_text(json.dumps(m.rules))
    dump('package/training.csv',logs)
def snapshot(m,info,b,arm,k):
    stats=m.stats(info);s=m.saved;n=b['N']
    assert 0<=s<=b['ceiling'] and (k!=0 or s==0)
    return dict(arm=arm,K=k,**stats,M=n-s,reduction=ratio(s,n),
             ceiling_frac=ratio(b['ceiling'],n),recovered=ratio(s,b['ceiling']),
             occ_per_symbol=ratio(stats['occ'],stats['used']))
def sweep(r,p,info,learned):
    w=weights(p); b=base(p); assert b['C']==1 and p[0][0]<0
    rows=[]; end={}; prior={}
    ci=0
    for arm in ('A','B','C','D','Cv','Dv'):
        strict=arm.endswith('v')
        mode=arm[0]
        m=Model(w if mode!='A' else {},mode,info if strict else None,learned[int(strict)])
        old=0
        for k in GRID:
            if mode!='A':m.advance(k)
            row=snapshot(m,info,b,arm,k)
            assert m.saved>=old and (not strict or not row['partial']);old=m.saved
            rows.append(dict(doc=r['doc'],**b,**row))
        if mode=='A':continue
        check_control(p,m)
        if arm=='D':
            # Re-run the exact path to the last possible merge, recording the first singleton.
            # This diagnostic work is separate from the K sweep.
            full=Model(w); repeat=None;single=None;returned=0
            while (pair:=full.top()) is not None:
                if full.freq[pair]==1 and single is None:
                    single=len(full.rules)
                    repeat=snapshot(full,info,b,'D','repeat')
                elif single is not None and full.freq[pair]>1:returned+=1
                full.step(pair)
            assert full.saved==b['ceiling'] and full.rules[:len(m.rules)]==m.rules
            full.check()
            if repeat is None:repeat=snapshot(full,info,b,'D','repeat')
            rows.append(dict(doc=r['doc'],**b,**repeat))
            end=dict(doc=r['doc'],first_single=single if single is not None else 'NA',
                exhaust=len(full.rules),exhaust_saved=full.saved,repeat_saved=repeat['saved'],
                repeat_rules=repeat['rules'],rebound=returned)
    return rows,end
def score(part):
    ds=[r for r in design() if r['split']=='eval']
    info=symbol_info(vocab())
    learned=[[tuple(map(tuple,t)) for t in json.loads(Path('private/rules'+str(i)).read_text())] for i in (0,1)]
    out=[];ends=[]
    for j,r in enumerate(ds[part:part+25]):
        if j and j%5==0 and 600<=part<675:safe()
        rows,end=sweep(r,load(r['doc']),info,learned)
        ends.append(end);out.extend(rows)
    assert ends
    dump('private/part%d.csv'%part,out);dump('private/end%d.csv'%part,ends)
    print('PASS',part,len(ends),flush=True)
def join():
    n=sum(r['split']=='eval' for r in design())
    for name,target in [('part','per-document'),('end','stopping')]:
        with open('package/'+target+'.csv','w') as out:
            for i in range(0,n,25):
                with open('private/'+name+str(i)+'.csv') as f:
                    if i:next(f)
                    for line in f:out.write(line)
def diagnostic():
    rows=[]
    for name in Path('private/test000.list').read_text().splitlines():
        p=load(name.split()[0]); b=base(p)
        assert b['C']==(4 if ' special' in name else 1)
        for mode in ('D','B'):
            m=Model(weights(p),mode);m.advance(256);m.check();check_control(p,m)
        rows.append(b)
    dump('package/mechanics.csv',rows)
if __name__=='__main__':
    cmd=sys.argv[1]
    if cmd=='fit':train(symbol_info(vocab()))
    if cmd=='tests':diagnostic()
    if cmd=='score':score(int(sys.argv[2]))
    if cmd=='join':join()
