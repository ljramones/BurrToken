from study import *
from itertools import takewhile
def equal(a,b):
    return sum(1 for _ in takewhile(lambda pair:pair[0]==pair[1],zip(a,b)))
def flat(p):
    return tuple(t for key in p for t in key)
def encoded(p,m,table):
    pos=0; out=[]
    for key in p:
        seq=m.symbols(key) if m is not None else [(i,) for i in key]
        assert tuple(i for s in seq for i in s)==key
        for s in seq:
            end=pos+sum(len(table[i]) if i>=0 else 0 for i in s)
            out.append((pos,end,s)); pos=end
    return out
def lcp(pre,post,stable):
    common=equal(pre,post)
    ids=0;inside=0;reused=0
    for j,(_,_,s) in enumerate(pre):
        ids+=len(s)
        if ids<=stable:inside+=1
        if j<common:reused+=len(s)
    assert 1<=common<=inside and reused<=stable
    return dict(pre_M=len(pre),post_M=len(post),reused=common,stable_M=inside,extra=inside-common,
                ordinary_M=len(pre)-inside,reused_ids=reused,extra_ids=stable-reused)
def adapt(doc,k):
    m=Model(weights(doc))
    m.advance(k); m.check()
    return m
def inventory(doc):return {s for _,_,s in doc if len(s)>1}
def size(keys):return 37+sum(8+len(s)*4 for s in keys) if keys else 0
def go(row,table):
    a=load(row['pre']); b=load(row['doc'])
    assert a[0]==b[0] and a[0][0]<0
    common=equal(a,b)
    if row['case']=='safe':assert common==len(a)
    else:assert common==len(a)-1
    n1=len(flat(a)); n2=len(flat(b))
    base_a=encoded(a,None,table);base_b=encoded(b,None,table)
    assert base_a[-1][1]==int(row['cut'])
    stable=equal(base_a,base_b)
    assert stable==equal(flat(a),flat(b))
    for k in (32,128):
        pre=adapt(a,k); whole=adapt(b,k)
        pa=encoded(a,pre,table);pb=encoded(b,whole,table)
        half=adapt(a,k//2)
        old=encoded(a,half,table);prefix=encoded(a[:common],half,table)
        suffix=adapt(b[common:],k-len(half.rules))
        tail=encoded(b[common:],suffix,table)
        offset=prefix[-1][1]
        joined=prefix+[(x+offset,y+offset,s) for x,y,s in tail]
        assert joined[-1][1]==pb[-1][1] and len(half.rules)+len(suffix.rules)<=k
        assert prefix==old[:len(prefix)] and flat([z for x,y,z in joined])==flat(b)
        for mode,prev,after,cost1,cost2 in [
            ('whole',pa,pb,len(pre.rules),len(whole.rules)),
            ('freeze',old,joined,len(half.rules),len(suffix.rules)),
            ('rerank_half_start',old,pb,len(half.rules),len(whole.rules))]:
            x=lcp(prev,after,stable)
            if mode=='freeze':assert x['reused']>=len(prefix)
            maps=inventory(after) | (inventory(prev) if mode=='freeze' else set())
            yield dict(**row,K=k,mode=mode,pre_N=n1,post_N=n2,base_stable=stable,
                base_lost=n1-stable,common_pieces=common-1,**x,
                pre_rules=cost1,new_pass_rules=cost2,
                post_saved=n2-len(after),loss=len(after)-len(pb),
                map_bytes=size(maps),retired=len(maps-inventory(after)))
if __name__=='__main__':
    rows=read('private/prefix.csv');out=[];table=vocab()
    for j,row in enumerate(rows):
        if j%8==0:safe()
        out.extend(go(row,table))
    dump('package/prefix.csv',out)
    print('PASS',len(rows),'prefix pairs',len(out),'rows')
