from study import *
import statistics as st,random
from itertools import groupby
def q(a,p):
    if not a:return 'NA'
    v=sorted(a);t=(len(v)-1)*p;i=int(t)
    return round(v[i]+(t-i)*(v[min(len(v)-1,i+1)]-v[i]),7)
def pct(n,d):
    return round(100*n/d,7) if d else 'NA'
def fields(rows):
    return {k:sum(int(r[k]) for r in rows) for k in
        'N P C ceiling M rules active saved used once occ valid partial partial_occ vocab map_bytes pair_visits type_visits rank_visits'.split()}
def sums(rows,n):return sum(int(r[n]) for r in rows)
def cells(r):
    c,d,l=r['cohort'],r['depth'],r['domain']
    yield c,d,l
    if c!='synthetic':yield c,d,'All'
    if c=='grouped':yield c,'all-lengths','All'
def ci(data,vals,diffs):
    if vals[0]['cohort']!='grouped' or len({v['group'] for v in vals})<5:return ('NA','NA')
    strata=defaultdict(lambda:defaultdict(Counter))
    for v,d in zip(vals,diffs):
        a=strata[v['domain']][v['group']]
        a['n']+=int(data[v['doc'],'A','0']['N']);a['d']+=d
    pools=[list(x.values()) for x in strata.values()]
    rng=random.Random(777);z=[]
    for _ in range(2000):
        draws=[rng.choice(p) for p in pools for _ in p]
        z.append(100*sum(a['d'] for a in draws)/sum(a['n'] for a in draws))
    return q(z,.025),q(z,.975)
def run():
    docs={r['doc']:r for r in design() if r['split']=='eval'}
    data={(r['doc'],r['arm'],r['K']):r for r in read('package/per-document.csv')}
    assert len(data)==len(docs)*61
    ends={r['doc']:r for r in read('package/stopping.csv')}
    buckets=defaultdict(list)
    cleanup={s.split()[1] for f in Path('logs').glob('*.out') for s in f.read_text().splitlines() if s.startswith('cleanup ')}
    for d,r in docs.items():
        for cell in cells(r):buckets[cell].append(d)
    curves=[];pairs=[];stops=[];matches=[];individual=[];recon=[];matchrows=[]
    for cell,ids in buckets.items():
        c,depth,dom=cell
        ds=[docs[d] for d in ids];n=len(ids)
        ctx=dict(cohort=c,depth=depth,domain=dom)
        meta=dict(**ctx,docs=n,groups=len({r['group'] for r in ds}) if c!='external' else 'NA',
                  bytes=sums(ds,'bytes'),cleanups=sum(d in cleanup for d in ids))
        es=[ends[d] for d in ids]
        nums=[int(e['first_single']) for e in es if e['first_single']!='NA']
        stops.append(dict(**meta,single_docs=len(nums),first_p05=q(nums,.05),first_med=q(nums,.5),
                 first_p95=q(nums,.95),rebound=sums(es,'rebound'),repeat_saved=sums(es,'repeat_saved'),
                 exhaust_saved=sums(es,'exhaust_saved'),exhaust_med=q([int(e['exhaust']) for e in es],.5),
                 exhaust_max=max(int(e['exhaust']) for e in es),
                 done256=sum(int(e['exhaust'])<=256 for e in es)))
        for k in list(map(str,GRID))+['repeat']:
            for arm in (['D'] if k=='repeat' else ['A','B','C','D','Cv','Dv']):
                rows=[data[d,arm,k] for d in ids]
                f=fields(rows);N=f['N']
                v=[100*int(r['saved'])/int(r['N']) for r in rows]
                assert f['N']-f['M']==f['saved']<=f['ceiling'] and f['ceiling']==N-f['P']-f['C']
                curves.append(dict(**meta,K=k,arm=arm,**f,pct=pct(f['saved'],N),
                     ceiling_pct=pct(f['ceiling'],N),recovered_pct=pct(f['saved'],f['ceiling']),
                     min_pct=q(v,0),p05=q(v,.05),p25=q(v,.25),median=q(v,.5),p75=q(v,.75),
                     p95=q(v,.95),max_pct=q(v,1),zero=sum(x==0 for x in v),zero_pct=pct(v.count(0),n),
                     used_mean=ratio(f['used'],n),once_pct=pct(f['once'],f['used']),
                     occ_per_symbol=ratio(f['occ'],f['used']),avg_map=ratio(f['map_bytes'],n)))
                if k=='0' and arm=='A':
                    recon.append(dict(**meta,**{key:f[key] for key in ('N','P','C','ceiling')},
                        ceiling_pct=pct(f['ceiling'],N)))
            if k=='repeat':continue
            for simple in ('B','C'):
                diffs=[];pcts=[];matched=[]
                for d in ids:
                    a=data[d,'D',k];b=data[d,simple,k]
                    diff=int(a['saved'])-int(b['saved'])
                    delta=100*diff/int(a['N']);diffs.append(diff);pcts.append(delta)
                    if dom!='All':
                        individual.append(dict(doc=d,K=k,against=simple,delta=diff,pp=round(delta,8)))
                    u=int(a['used'])
                    if not u:continue
                    choices=[data[d,simple,str(j)] for j in GRID if int(data[d,simple,str(j)]['used'])]
                    if not choices:continue
                    m=min(choices,key=lambda z:(abs(int(z['used'])-u),int(z['K'])))
                    if abs(int(m['used'])-u)>max(1,u*.10):continue
                    item=dict(doc=d,K=k,against=simple,other_K=m['K'],D_used=u,other_used=int(m['used']),
                         D_saved=int(a['saved']),other_saved=int(m['saved']),N=int(a['N']))
                    matched.append(item)
                    if dom!='All':matchrows.append(item)
                l,h=ci(data,ds,diffs)
                pairs.append(dict(**ctx,K=k,against=simple,docs=n,delta=sum(diffs),pp=pct(sum(diffs),N),
                    median=q(pcts,.5),p05=q(pcts,.05),p95=q(pcts,.95),win=sum(x>0 for x in diffs),
                    tie=diffs.count(0),loss=sum(x<0 for x in diffs),worst=q(pcts,0),worst_doc=ids[pcts.index(min(pcts))],
                    best=q(pcts,1),ci_low=l,ci_high=h))
                nm=sums(matched,'N')
                matches.append(dict(**ctx,K=k,against=simple,eligible=n,matched=len(matched),
                    mean_K=ratio(sums(matched,'other_K'),len(matched)),D_used=sums(matched,'D_used'),
                    other_used=sums(matched,'other_used'),N=nm,D_pct=pct(sums(matched,'D_saved'),nm),
                    other_pct=pct(sums(matched,'other_saved'),nm),
                    pp=pct(sums(matched,'D_saved')-sums(matched,'other_saved'),nm)))
    for name,rows in [('curves',curves),('paired',pairs),('stops',stops),('matched',matches),
            ('doc-deltas',individual),('reconciliation',recon),('doc-matches',matchrows)]:
        dump('package/'+name+'.csv',rows)
    for name in ('4K','32K'):
        a=next(r for r in recon if r['depth']==name and r['cohort']=='external' and r['domain']=='All')
        assert tuple(a[x] for x in ('docs','bytes','N','P','ceiling'))=={
          '4K':(600,8539800,2217804,1923246,293958),'32K':(64,7393216,1924335,1666382,257889)}[name]
    groups=defaultdict(list)
    for r in read('package/prefix.csv'):
        for dom in (r['domain'],'All'):
            groups[r['depth'],dom,r['case'],r['K'],r['mode']].append(r)
    out=[]
    for (dep,dom,case,k,mode),a in groups.items():
        f={key:sums(a,key) for key in 'pre_N post_N base_stable base_lost pre_M post_M reused stable_M extra ordinary_M reused_ids extra_ids post_saved loss map_bytes retired'.split()}
        vals=[100*int(x['extra'])/int(x['stable_M']) for x in a]
        out.append(dict(depth=dep,domain=dom,case=case,K=k,mode=mode,docs=len(a),**f,
            extra_pct=pct(f['extra'],f['stable_M']),extra_id_pct=pct(f['extra_ids'],f['base_stable']),
            median=q(vals,.5),p95=q(vals,.95),max_pct=q(vals,1),affected=sum(x>0 for x in vals),
            reduction=pct(f['post_saved'],f['post_N']),loss_pp=pct(f['loss'],f['post_N'])))
    dump('package/prefix-summary.csv',out)
    print('validated',len(data),'rows',len(buckets),'cells')
if __name__=='__main__':run()
