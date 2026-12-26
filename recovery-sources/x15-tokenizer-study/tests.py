import random,json
from pairs import *

def brute(doc,limit):
    s=[[(t,) for t in k] for k in doc]
    order=[]; hits=[]
    for _ in range(limit):
        f={}
        for w in s:
            for i in range(len(w)-1):
                p=w[i],w[i+1]; f[p]=1+f.get(p,0)
        if not f:break
        p=min(f,key=lambda z:(-f[z],z)); order.append(p)
        total=0
        for w in s:
            i=0
            while i<len(w)-1:
                if (w[i],w[i+1])==p:
                    w[i:i+2]=[w[i]+w[i+1]]; total+=1
                i+=1
        hits.append(total)
    return order,hits,s

def reject(fn):
    try:fn()
    except AssertionError:return
    raise AssertionError('corruption accepted')

def run(doc):
    w=weights(doc); d=Model(w)
    assert d.saved==0 and d.check()=={}
    for k in GRID:
        d.advance(k); d.check()
        r,h,s=brute(doc,k)
        assert r==d.rules and h==d.hits
        for key,seq in zip(doc,s):
            assert (d.symbols(key) if key else [])==seq
        if not d.top():break
    c=Model(w,'C',rules=d.rules); c.advance(256)
    assert c.state==d.state and c.hits==d.hits
    b=Model(w,'B'); b.advance(256); b.check()
    assert all(len(a)==len(t)==1 for a,t in b.rules)
    return d.rules,d.hits,b.rules,b.hits

def main():
    randomizer=random.Random(777)
    docs=[[(),(3,)],[(2,2,2)],[(2,3),(1,4)],[(1,2,1,2,1,2)],[(1,23),(12,3)],[]]
    for _ in range(400):
        docs.append([tuple(randomizer.randrange(5) for _ in range(randomizer.randrange(10)))
                     for i in range(randomizer.randrange(1,8))])
    first=[run(d) for d in docs]
    assert first==[run(list(reversed(d))) for d in reversed(docs)][::-1]
    assert first[1][1]==[1,1] and first[2][0][0]==((1,),(4,))
    assert first[4][0][0]!=first[4][0][1]
    corrupted=Model(weights([(1,2),(3,4)]))
    corrupted.state={(1,2):[(1,),(2,3)],(3,4):[(4,)]};corrupted.saved=1
    reject(corrupted.check)
    corrupted.state={(1,2):[(1,3)],(3,4):[(3,),(4,)]}
    reject(corrupted.check)
    i=symbol_info({1:b'\xe2',2:b'\x82',3:b'\xac',4:b'\xe2\x82\xac',5:b'A'})
    assert i((1,2))==(False,False) and i((1,2,3))==(True,True)
    valid=Model(weights([(1,2,3,5)]),'D',i);valid.advance(2)
    assert not valid.saved
    print(json.dumps(dict(random_cases=400,seed=777,hand_cases=6,negative_checks=2,
        passed=['independent recount and direct splice','recursive replay','fresh and reversed',
                'empty and singleton','overlap','ties','tuple collision','boundary rejection',
                'incorrect expansion rejection','byte validity and exact match'])))
if __name__=='__main__':main()
