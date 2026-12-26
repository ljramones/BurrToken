"""Resident worker for the Python-facing tokenizers. Mirrors Measure.java: same inputs, checks, batches and output rows.

Each library does its own splitting and merging from the converted GGUF vocabulary. Burr is never loaded.
Usage: external.py DIR DEFINITION PROFILE SPANS MODE ACTION [WORKLOAD WARM BATCH PROBE TAILS]
"""
import sys,os,json,time,hashlib,struct,platform
os.environ['TOKENIZERS_PARALLELISM']='false';os.environ['RAYON_NUM_THREADS']='1'
from pathlib import Path
BOS=128000

class TikToken:
    """OpenAI tiktoken through its Python binding. Returns a Python list of IDs."""
    def __init__(self,d):
        import tiktoken
        self.lib=tiktoken
        ranks={bytes.fromhex(k):int(v) for k,v in (l.split('\t') for l in (d/'ranks.tsv').read_text().splitlines())}
        special={bytes.fromhex(k).decode():int(v) for k,v in (l.split('\t') for l in (d/'specials.tsv').read_text().splitlines())}
        self.enc=tiktoken.Encoding('llama31',pat_str=json.loads((d/'definition.json').read_text())['pattern'],mergeable_ranks=ranks,special_tokens=special)
    def encode(self,text,bos,special):
        ids=self.enc.encode(text,allowed_special='all') if special else self.enc.encode_ordinary(text)
        return [BOS,*ids] if bos else ids
    def decode(self,ids):return self.enc.decode_bytes(ids)

class HuggingFace:
    """Hugging Face Tokenizers through its Python binding. The template post-processor adds BOS."""
    def __init__(self,d):
        import tokenizers
        self.lib=tokenizers
        self.enc=tokenizers.Tokenizer.from_file(str(d/'tokenizer.json')).compile()
    def encode(self,text,bos,special):return self.enc.encode(text,add_special_tokens=bos,encode_special_tokens=not special).ids
    def decode(self,ids):return self.enc.decode(ids,skip_special_tokens=False).encode()

class GigaToken:
    """Gigatoken's native in-memory call. It always recognizes controls, so ordinary text uses an instance without any."""
    def __init__(self,d):
        import gigatoken,numpy
        self.lib=gigatoken;self.np=numpy
        data=json.loads((d/'tokenizer.json').read_text())
        self.control=gigatoken.Tokenizer.from_json(json.dumps(data,ensure_ascii=False))
        data.update(added_tokens=[],post_processor=None)
        self.enc=gigatoken.Tokenizer.from_json(json.dumps(data,ensure_ascii=False))
        self.head=numpy.array([BOS],dtype=numpy.uint32)
    def encode(self,text,bos,special):
        ids=(self.control if special else self.enc).encode(text)
        return self.np.concatenate((self.head,ids)) if bos else ids
    def decode(self,ids):return bytes(self.control.decode(list(map(int,ids))))

class TueToken:
    """tuetoken's packed output viewed as a numpy array, the same kind of result Gigatoken returns."""
    def __init__(self,d):
        import tuetoken,numpy
        self.lib=tuetoken;self.np=numpy
        self.enc=tuetoken.Tokenizer(str(d/'tokenizer.json'))
        added=json.loads((d/'tokenizer.json').read_text())['added_tokens'];no=[False]*len(added)
        self.enc.set_special_tokens([a['content'] for a in added],[a['id'] for a in added],no,no,0)
        self.head=numpy.array([BOS],dtype=numpy.uint32)
    def encode(self,text,bos,special):
        np=self.np
        ids=np.array(self.enc.encode_special(text),dtype=np.uint32) if special else np.frombuffer(self.enc.encode_to_bytes(text),dtype=np.uint32)
        return np.concatenate((self.head,ids)) if bos else ids
    def decode(self,ids):return self.enc.decode(list(map(int,ids)),skip_special_tokens=False).encode()

MODES=dict(TIKTOKEN=TikToken,HUGGINGFACE=HuggingFace,GIGATOKEN=GigaToken,TUETOKEN=TueToken)

class Worker:
    def __init__(self,folder,definition,profile,spans,mode):
        self.dir,self.profile,self.spans,self.mode=Path(folder),profile,spans,mode
        self.arm=MODES[mode](Path(definition))
        read=lambda n:(self.dir/'prompts'/n).read_bytes().decode()
        self.unseen=False;self.ring=self.next=0
        self.short,self.extra=read('short-prefix.txt'),read('extra-prefix.txt')
    def load(self,depth):
        self.depth=depth
        rows=(self.dir/'prompts'/f"tokens-{'4' if depth==4096 else '32'}k.csv").read_text().splitlines()[1:depth+1]
        self.expected=[int(r.split(',')[1]) for r in rows]
        assert len(self.expected)==depth
        enc,short,extra=self.arm.encode,self.short,self.extra
        if depth==4096:self.call=lambda:enc(short,True,False)
        elif self.mode in ('GIGATOKEN','TUETOKEN'):
            join=self.arm.np.concatenate
            self.call=lambda:join((enc(extra,True,False),enc(short,False,False)))
        else:
            def both():
                ids=enc(extra,True,False);ids+=enc(short,False,False);return ids
            self.call=both
    def texts(self,name):
        def records(path,size):
            data=path.read_bytes();at=0
            while at<len(data):
                n=struct.unpack_from('>I',data,at)[0]*size;at+=4
                yield data[at:at+n];at+=n
        text=[x.decode() for x in records(self.dir/'unseen'/(name+'.docs'),1)]
        ids=[list(struct.unpack(f'>{len(x)//4}i',x)) for x in records(self.dir/'unseen'/(name+'.ids'),4)]
        assert len(text)==len(ids)
        return text,ids
    def use_unseen(self):
        self.unseen=True;self.warmed,self.scored=self.texts(f'{self.depth}-warm'),self.texts(f'{self.depth}-scored')
    def pick(self,n,kind):
        if kind=='warm':
            k=[(self.ring+i)%len(self.warmed[0]) for i in range(n)];self.ring+=n;t=self.warmed
        else:
            k=range(self.next,self.next+n);self.next+=n;t=self.scored
        return [t[0][i] for i in k],[t[1][i] for i in k]
    def check(self,ids,want=None):
        ids=ids if isinstance(ids,list) else ids.tolist();want=want or self.expected
        if ids!=want:
            at=next((i for i,(a,b) in enumerate(zip(ids,want)) if a!=b),min(len(ids),len(want)))
            raise AssertionError(f'ordered ID {at}')
    def interval(self,n,kind):
        results=[None]*n;expected=self.expected;want=[expected]*n
        if self.unseen and kind!='empty':
            texts,want=self.pick(n,kind);encode=self.arm.encode
            cpu=time.process_time_ns();start=time.perf_counter_ns()
            for i in range(n):results[i]=encode(texts[i],True,False)
        else:
            call=(lambda:expected) if kind=='empty' else self.call
            cpu=time.process_time_ns();start=time.perf_counter_ns()
            for i in range(n):results[i]=call()
        ns=time.perf_counter_ns()-start;cpu=time.process_time_ns()-cpu
        for r,w in zip(results,want):self.check(r,w)
        if kind!='empty' and len(set(map(id,results)))!=n:raise AssertionError('aliased IDs')
        print(json.dumps(dict(kind=kind,n=n,ns=ns,cpu_ns=cpu)),flush=True)
    def digest(self,*fields):
        h=hashlib.sha256()
        for x in fields:b=x.encode();h.update(struct.pack('>Q',len(b))+b)
        return h.hexdigest()
    def verify(self,stage,failures):
        pinned=count=0
        for line in (self.dir/'pinned.tsv').read_text().splitlines()[1:]:
            case,bos,special,text,want=line.split('\t')[:5]
            text=bytes.fromhex(text).decode();want=[int(x) for x in want.split(',') if x]
            ids=list(map(int,self.arm.encode(text,bos=='1',special=='1')));pinned+=1
            if ids!=want:failures.append(dict(stage=stage,suite='pinned',case=case,bos=bos,special=special,at=next((i for i,(a,b) in enumerate(zip(ids,want)) if a!=b),min(len(ids),len(want))),got=ids[:12],want=want[:12]))
            elif self.arm.decode(ids[1:] if bos=='1' else ids)!=text.encode():failures.append(dict(stage=stage,suite='decode',case=case))
        out=['case\tinput_sha256\tids']
        lines=[l.split('\t') for l in (self.dir/'replay.tsv').read_text().splitlines()]
        def row(f):
            case,policy,text=f[0],f[1],bytes.fromhex(f[2]).decode()
            ids=list(map(int,self.arm.encode(text,'bos' in policy,policy=='control')))
            if 'eos' in policy:ids.append(128009)
            return case+'\t'+self.digest(case,self.profile,policy,self.spans,text)+'\t'+(' '.join(map(str,ids)) or '-')
        rows={f[0]:row(f) for f in lines}
        # Replay the two interleaved sessions alternately. Cached state must not leak between them.
        by={f[0]:f for f in lines}
        for i in range(1,5):
            for s in 'ab':
                k=f'interleave-{s}.0{i}'
                if row(by[k])!=rows[k]:failures.append(dict(stage=stage,suite='interleave',case=k))
        native={l.split('\t')[0]:l for l in (self.dir/'native.tsv').read_text().splitlines()[1:]}
        for k,r in rows.items():
            count+=1
            if r!=native[k]:failures.append(dict(stage=stage,suite='planned',case=k))
        for d in (4096,32768):
            self.load(d)
            try:self.check(self.call())
            except AssertionError as e:failures.append(dict(stage=stage,suite='prompt',case=str(d),error=str(e)))
        for name in ('4096-warm','4096-scored','32768-warm','32768-scored'):
            for i,(t,want) in enumerate(zip(*self.texts(name))):
                if list(map(int,self.arm.encode(t,True,False)))!=want:failures.append(dict(stage=stage,suite='unseen',case=f'{name} {i}'))
        (self.dir/f'{self.mode}.{stage}.tsv').write_text('\n'.join(out+list(rows.values()))+'\n')
        print(stage,'pinned',pinned,'planned',count,'failures so far',len(failures),flush=True)

if __name__=='__main__':
    folder,definition,profile,spans,mode,action=sys.argv[1:7]
    w=Worker(folder,definition,profile,spans,mode)
    if action=='verify':
        failures=[]
        w.verify('before',failures)
        for d,n in ((4096,512),(32768,64)):
            w.load(d)
            for _ in range(n):
                try:w.check(w.call())
                except AssertionError:break
        w.verify('after',failures)
        (w.dir/f'{mode}.failures.json').write_text(json.dumps(failures,indent=1)+'\n')
        sys.exit(bool(failures))
    workload=sys.argv[7];warm,n,probe,tails=map(int,sys.argv[8:12])
    w.load(int(workload.split('-')[0]))
    w.check(w.call())
    if workload.endswith('-unseen'):w.use_unseen()
    for _ in range(16):w.interval(warm,'warm')
    if action=='diagnostic':
        w.interval(n,'empty');w.interval(probe//2,'half')
        for _ in range(5):w.interval(probe,'probe')
    elif action=='tail':
        for _ in range(tails):w.interval(1,'latency')
    elif action=='sample':
        for _ in range(48):w.interval(n,'measure')
    else:raise AssertionError(action)
