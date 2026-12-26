"""X15 offline pair laboratory. Keys are tuples of original ordinary IDs."""
from collections import Counter, defaultdict
from heapq import heappop, heappush, heapify
from functools import lru_cache
from itertools import pairwise

GRID=(0,1,2,4,8,16,32,64,128,256)
def symbol_info(vocab):
    ordinary=set(vocab.values())
    @lru_cache(120000)
    def classify(ids):
        raw=b''.join(vocab[i] for i in ids)
        try: raw.decode('utf-8',errors='strict'); valid=True
        except UnicodeDecodeError: valid=False
        return valid,raw in ordinary
    return classify

def rewrite(seq,pair):
    changed=[]; i=hits=0
    a,b=pair
    while i<len(seq):
        if seq[i]==a and i+1<len(seq) and seq[i+1]==b:
            changed.append(a+b); i+=2; hits+=1
        else: changed.append(seq[i]); i+=1
    assert hits
    return changed,hits

class Model:
    # Compress identical pieces into weighted types. No adjacency connects pieces.
    def __init__(self,weights,mode='D',valid=None,rules=()):
        self.mode=mode; self.valid=valid
        self.w=weights; self.state={}; self.index=defaultdict(set)
        self.freq=Counter(); self.work=self.physical=self.saved=self.active=0
        self.rules=[]; self.hits=[]; self.heap=[]
        for key in self.w:
            self.state[key]=[(i,) for i in key]
            self.change(key,1,None)
        if mode=='B':self.order=sorted(self.freq,key=lambda x:(-self.freq[x],x))
        if mode=='C':self.order=rules
        if mode=='D':
            self.heap=[(-v,e) for e,v in self.freq.items()]; heapify(self.heap)
    def change(self,k,sign,dirty):
        seq=self.state[k]; n=self.w[k]; cost=len(seq)-1
        self.work+=cost*n; self.physical+=cost
        for a,b in pairwise(seq):
            if self.valid and not self.valid(a+b)[0]:continue
            p=a,b
            if sign>0:self.index[p].add(k)
            else:self.index[p].discard(k)
            if self.mode!='C':
                self.freq[p]+=sign*n
                if dirty is not None:dirty.add(p)
    def top(self):
        if self.mode!='D':
            j=len(self.rules)
            return self.order[j] if j<len(self.order) else None
        while self.heap:
            v,p=self.heap[0]
            if self.freq[p]==-v:return p
            heappop(self.heap)
        return None
    def step(self,p):
        dirty=set() if self.mode=='D' else None
        total=0
        for k in tuple(self.index.get(p,())):
            self.change(k,-1,dirty)
            self.state[k],hits=rewrite(self.state[k],p)
            self.change(k,1,dirty)
            total+=self.w[k]*hits
        if dirty is not None:
            assert total>0
            for q in dirty:
                if self.freq[q]: heappush(self.heap,(-self.freq[q],q))
        self.saved+=total; self.active+=int(total>0); self.hits.append(total); self.rules.append(p)
        return total
    def advance(self,k):
        while len(self.rules)<k:
            p=self.top()
            if p is None:break
            self.step(p)
    def symbols(self,key):
        return self.state[key] if len(key)>1 else [(key[0],)]
    def check(self):
        used=Counter(); saved=0
        for k,seq in self.state.items():
            assert all(s for s in seq) and tuple(i for s in seq for i in s)==k
            saved+=self.w[k]*(len(k)-len(seq))
            for s in seq:
                if len(s)>1:used[s]+=self.w[k]
        assert saved==self.saved
        return used
    def stats(self,info):
        u=self.check(); v=b=m=partial_hits=0
        for s,hits in u.items():
            ok,match=info(s)
            v+=ok; m+=match
            b+=8+4*len(s); partial_hits+=0 if ok else hits
        return dict(rules=len(self.rules),active=self.active,saved=self.saved,
                    used=len(u),once=sum(x==1 for x in u.values()),occ=sum(u.values()),
                    valid=v,partial=len(u)-v,partial_occ=partial_hits,vocab=m,
                    map_bytes=37+b if u else 0,pair_visits=self.work,
                    type_visits=self.physical,rank_visits=self.physical if self.mode=='D' else
                    sum(len(k)-1 for k in self.w) if self.mode=='B' else 0)
def weights(pieces):
    return Counter(key for key in pieces if len(key)>1)
