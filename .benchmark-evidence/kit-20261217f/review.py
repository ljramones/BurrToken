from pathlib import Path
import json,statistics,sys,collections
D=Path(__file__).resolve().parent
median=statistics.median
def read(p):return json.loads(p.read_bytes())
def stats(rows):
    out=[]
    for r in rows:
        mo=[i/r['ops']/1000 for i in r['ns']]
        a,b=[statistics.mean(x for x,y in zip(mo,r['order']) if y==z) for z in 'AB']
        out.append((a,b,a-b,a/b,r['order']))
    return out
def summarize(rows):
    d=stats(rows);s=[x[2] for x in d];noise=median(map(abs,s))
    return dict(blocks=len(d),a_us=median(x[0] for x in d),b_us=median(x[1] for x in d),signed_us=median(s),absolute_us=noise,min_us=min(s),max_us=max(s),ratio=median(x[3] for x in d),pct_noise=noise/median(x[0] for x in d)*100,sequence_us=s,by_order={order:median(x[2] for x in d if x[-1]==order) for order in ('ABBA','BAAB') if any(x[-1]==order for x in d)})
def diag():
    data={}
    for p in sorted((D/'runs').glob('diag-*/rows.json')):
        rows=read(p);env=read(p.parent/'environment.json')
        groups=collections.defaultdict(list)
        for r in rows:groups[r['kind']].append(r['ns']/r['n']/1000)
        med=median(groups['probe'])
        jit=p.parent/'jit.log'
        relevant=[l for l in jit.read_text().splitlines() if any(x in l for x in ('E2Encoder','Tokenizer::','PackedEncoder','VectorPlanes','Measure::','MeasureLibrary::'))] if jit.exists() else []
        data[p.parent.name]=dict(warm=groups['warm'],empty_us=groups['empty'][0],half_us=groups['half'][0],probe=groups['probe'],probe_us=med,spread_pct=100*(max(groups['probe'])-min(groups['probe']))/med,overhead_pct=100*groups['empty'][0]/med,elapsed_s=env['elapsed_s'],last_jit=relevant[-1][:170] if relevant else None)
    return data
if __name__=='__main__':
    for k,x in diag().items():print(k,'empty%',round(x['overhead_pct'],4),'last warms, half, probes (us)',[round(y,1) for y in x['warm'][-2:]+[x['half_us']]+x['probe']],x['last_jit'])
    for key in read(D/'aa-plan.json')['cells']:
        rows=[read(q) for q in sorted(D.glob('aa-'+key+'-*.json'))]
        if rows:print(key,json.dumps(summarize(rows),default=str))
    if (D/'processes.jsonl').exists():
        env=[json.loads(l) for l in (D/'processes.jsonl').read_text().splitlines()]
        print('completed',len(env),'mean wall',round(statistics.mean(x['elapsed_s'] for x in env),1),'idle samples',collections.Counter(len(x['idle']['tries']) for x in env))
