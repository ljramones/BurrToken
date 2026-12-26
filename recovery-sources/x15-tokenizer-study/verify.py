"""Offline arithmetic checks. Run with an ordinary Python interpreter, assertions enabled."""
from pathlib import Path
from collections import defaultdict
import sys,csv,hashlib,json
root=Path(__file__).resolve().parent
def read(name):
    with open(root/(name+'.csv')) as f:return list(csv.DictReader(f))
def main():
    if not __debug__:raise RuntimeError('enable assertions')
    def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
    manifest=root/'SHA256SUMS'
    if manifest.exists():
        for line in manifest.read_text().splitlines():
            h,name=line.split('  ',1)
            assert Path(name).name==name and sha(root/name)==h
    e=json.loads((root/'environment.json').read_text())
    assert sha(root/'PLAN.md')==e['plan_sha256']
    assert sum(int(a['docs']) for a in read('batches'))==e['traced']
    data=read('data'); docs={r['doc']:r for r in data if r['split']=='eval'}
    assert not {r['group'] for r in data if r['split']=='fit'}&{r['group'] for r in docs.values()}
    assert len(data)==len({r['doc'] for r in data})==757
    groups=defaultdict(list); save={}; prev={}; metrics={}
    for r in read('per-document'):
        name=r['doc'];arm=r['arm'];k=r['K'];ds=docs[name]
        n,p,c,m,s,u,occ,ceil,once,valid,partial,act,nr=[int(r[x]) for x in
            'N P C M saved used occ ceiling once valid partial active rules'.split()]
        assert 0<=s==n-m<=ceil==n-p-c and c==1
        assert abs(float(r['reduction'])-s/n)<1e-8
        assert 0<=once<=u==valid+partial<=occ<=s and act<=nr
        if arm.endswith('v'):assert partial==0
        if k=='0' or arm=='A':assert s==nr==occ==0
        if k!='repeat':
            assert nr<=int(k) and s>=prev.get((name,arm),0)
            prev[name,arm]=s
        assert (name,arm,k) not in save
        save[name,arm,k]=s;metrics[name,arm,k]=r
        for label in {(ds['depth'],ds['domain']),(ds['depth'],'All'),('all-lengths','All')}:
            groups[ds['cohort'],*label,arm,k].append(r)
    assert len(save)==61*len(docs)
    for r in read('curves'):
        a=groups[tuple(r[x] for x in ('cohort','depth','domain','arm','K'))]
        assert len(a)==int(r['docs'])
        for field in 'N M P C saved ceiling used partial vocab once occ map_bytes type_visits'.split():
            assert int(r[field])==sum(int(t[field]) for t in a)
        assert abs(float(r['pct'])-100*int(r['saved'])/int(r['N']))<1e-6
    for r in read('doc-deltas'):
        d=r['doc'];k=r['K']
        assert int(r['delta'])==save[d,'D',k]-save[d,r['against'],k]
    for r in read('stopping'):
        d=r['doc']
        assert int(r['exhaust_saved'])==int(metrics[d,'D','0']['ceiling'])
        assert int(r['repeat_saved'])==save[d,'D','repeat']
    for r in read('prefix'):
        def v(x):return int(r[x])
        assert v('pre_N')==v('base_lost')+v('base_stable')
        assert v('pre_M')==v('ordinary_M')+v('extra')+v('reused')
        assert v('base_stable')==v('extra_ids')+v('reused_ids')
        assert v('post_saved')+v('loss')==save[r['doc'],'D',r['K']]
        if r['case']=='safe':assert v('base_lost')==0
        if r['mode']=='freeze':
            assert v('pre_rules')+v('new_pass_rules')<=v('K')
            if r['case']=='safe':assert not v('extra')
    print('PASS — checksums if present, split,',len(save),'arm checkpoints, curves, paired deltas, exhaustion and',len(read('prefix')),'append comparisons')
if __name__=='__main__':main()
