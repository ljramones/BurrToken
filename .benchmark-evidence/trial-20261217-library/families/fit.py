import struct,sys,json,os
def gguf(path):
    f=open(path,'rb')
    if f.read(4)!=b'GGUF': return None
    ver,nt,nk=struct.unpack('<IQQ',f.read(20))
    F={0:'B',1:'b',2:'H',3:'h',4:'I',5:'i',6:'f',7:'?',10:'Q',11:'q',12:'d'}
    def st():
        n,=struct.unpack('<Q',f.read(8)); return f.read(n).decode('utf-8','replace')
    def val(t):
        if t==8: return st()
        if t==9:
            et,n=struct.unpack('<IQ',f.read(12))
            if et==8: return [st() for _ in range(n)]
            return list(struct.unpack('<%d%s'%(n,F[et]),f.read(n*struct.calcsize('<'+F[et]))))
        return struct.unpack('<'+F[t],f.read(struct.calcsize('<'+F[t])))[0]
    d={}
    for _ in range(nk):
        k=st();t,=struct.unpack('<I',f.read(4));v=val(t)
        if k.startswith('tokenizer.'): d[k[10:]]=v
    return d
def bytelen(s): return len(s)
def report(name,toks,types,merges,model,pre):
    n=len(toks);ids={}
    dup=0
    for i,t in enumerate(toks):
        if t in ids: dup+=1
        else: ids[t]=i
    last=-1;bad=0;first=None;missing=0;ties=0;maxtie=0;run=0
    for r,m in enumerate(merges or []):
        a,_,b=m.partition(' ')
        t=ids.get(a+b)
        if t is None or a not in ids or b not in ids: missing+=1; continue
        if t==last: run+=1;ties+=1;maxtie=max(maxtie,run)
        else: run=0
        if t<last:
            bad+=1
            if first is None: first=(r,m,t,last)
        last=t
    from collections import Counter
    print(json.dumps(dict(name=name,model=model,pre=pre,tokens=n,fits17=n<(1<<17)-1,fits18=n<(1<<18)-1,merges=len(merges or []),missing=missing,out_of_order=bad,first=first,max_tie=maxtie,duplicates=dup,types=dict(Counter(types or [])))))
for p in sys.argv[1:]:
    try:
        if p.endswith('.json'):
            j=json.load(open(p));m=j['model'];v=m['vocab'];n=max(max(v.values()),max([a['id'] for a in j.get('added_tokens',[])] or [0]))+1
            toks=['\0%d'%i for i in range(n)]
            for k,i in v.items(): toks[i]=k
            for a in j.get('added_tokens',[]): toks[a['id']]=a['content']
            me=[x if isinstance(x,str) else ' '.join(x) for x in m['merges']]
            report(p.split('/')[-2],toks,None,me,m['type'],json.dumps(j.get('pre_tokenizer'))[:300]);print('   normalizer',j.get('normalizer'),'post',str(j.get('post_processor'))[:120])
        else:
            d=gguf(p)
            if d is None: print(os.path.basename(p),'not GGUF',os.path.getsize(p));continue
            report(os.path.basename(p),d.get('ggml.tokens',[]),d.get('ggml.token_type'),d.get('ggml.merges'),d.get('ggml.model'),d.get('ggml.pre'))
            print('   flags',{k:v for k,v in d.items() if not isinstance(v,(list,str))})
    except Exception as e: print(p,'ERR',type(e).__name__,e)
