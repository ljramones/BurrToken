"""Post-plan sensitivity. Freeze the same training list through exhaustion.
Match D back down to the final inventory of C. Never select on saved positions."""
from study import *
from aggregate import cells,pct
def main():
    ds=design();train=Counter();info=symbol_info(vocab())
    for r in ds:
        if r['split']=='fit':train.update(weights(load(r['doc'])))
    fit=Model(train);fit.advance(sum((len(k)-1)*n for k,n in train.items()))
    assert fit.top() is None and json.loads(json.dumps(fit.rules[:256]))==json.loads(Path('private/rules0').read_text())
    dump('package/fit-exhaust.csv',[dict(**fit.stats(info),dictionary_bytes=37+len(fit.rules)*8)])
    out=[];used=defaultdict(Counter);freq=defaultdict(Counter)
    ref={(a['doc'],a['K']):a for a in read('package/per-document.csv') if a['arm']=='C'}
    for j,r in enumerate(ds):
        if r['split']!='eval':continue
        if j%50==0 or (600<=j<665 and j%10==0):safe()
        doc=r['doc'];p=load(doc);w=weights(p);n=sum(map(len,p))
        c=Model(w,'C',rules=fit.rules);targets=[]
        for k in (32,128,len(fit.rules)):
            c.advance(k); u=c.check()
            if k<=128:
                assert c.saved==int(ref[doc,str(k)]['saved']) and len(u)==int(ref[doc,str(k)]['used'])
            targets.append((k,len(u),c.saved))
        # Each step changes the occupied inventory by at most one upwards.
        # Stop at the first exact match. Recompute cardinality from live symbols.
        targets_n={z for k,z,s in targets};found={0:(0,0)}
        d=Model(w);counts=Counter()
        for k in range(1,257):
            pair=d.top()
            if pair is None:break
            hits=d.step(pair)
            for t in pair:
                if len(t)>1:
                    counts[t]-=hits
                    if not counts[t]:del counts[t]
            counts[pair[0]+pair[1]]+=hits
            u=len(counts)
            if u in targets_n and u not in found:
                assert counts==d.check()
                found[u]=(k,d.saved)
            if k in (16,32,128):
                assert counts==d.check()
            if k>=128 and targets_n.issubset(found):break
        for k,z,s in targets:
            matched=found.get(z)
            out.append(dict(doc=doc,C_K=k,C_used=z,C_saved=s,N=n,
              D_K=matched[0] if matched else 'NA',D_saved=matched[1] if matched else 'NA'))
        # Count request-local usage and cross-request identity distribution.
        if r['cohort']=='external':
            m=Model(w)
            for k in (16,32,128):
                m.advance(k);counts=m.check()
                for label in ('All',r['domain']):
                    idx=(r['depth'],label,k)
                    used[idx].update(counts.keys());freq[idx].update(counts.values())
    dump('package/inventory-doc.csv',out)
    dist=[];hist=[]
    for (dep,dom,k),t in used.items():
        h=freq[dep,dom,k];ctx=dict(depth=dep,domain=dom,K=k)
        dist.append(dict(**ctx,distinct=len(t),request_types=sum(t.values()),
              one_request=sum(v==1 for v in t.values()),max_requests=max(t.values()),
              occurrences=sum(n*cnt for n,cnt in h.items())))
        for hits,n in sorted(h.items()):hist.append(dict(**ctx,occurrences=hits,symbols=n))
    dump('package/identity.csv',dist);dump('package/histogram.csv',hist)
    byid={d['doc']:d for d in ds}
    b=defaultdict(list)
    for a in out:
        for c,dep,dom in cells(byid[a['doc']]):b[c,dep,dom,a['C_K']].append(a)
    summary=[]
    for (cohort,depth,domain,k),rows in b.items():
        valid=[a for a in rows if a['D_K']!='NA' and a['C_used']>0]
        den=sum(a['N'] for a in valid)
        summary.append(dict(cohort=cohort,depth=depth,domain=domain,C_K=k,docs=len(rows),
            C_all=pct(sum(a['C_saved'] for a in rows),sum(a['N'] for a in rows)),
            matched=len(valid),zero=sum(a['C_used']==0 for a in rows),N=den,
            used=ratio(sum(a['C_used'] for a in valid),len(valid)),
            D_K=ratio(sum(a['D_K'] for a in valid),len(valid)),
            D_pct=pct(sum(a['D_saved'] for a in valid),den),
            C_pct=pct(sum(a['C_saved'] for a in valid),den),
            pp=pct(sum(a['D_saved']-a['C_saved'] for a in valid),den),
            loss=sum(a['D_saved']<a['C_saved'] for a in valid)))
    dump('package/inventory.csv',summary)
    print('PASS',len(out),'exact-inventory probes. Fitted',len(fit.rules),'rules.')
if __name__=='__main__':main()
