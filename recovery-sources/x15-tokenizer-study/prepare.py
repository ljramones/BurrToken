from pathlib import Path
import csv,random,hashlib,json,re,struct,sys,os
from collections import defaultdict,Counter
def sha(data):return hashlib.sha256(data).hexdigest()
def key(x):return sha(('777|'+x).encode())[:20]
def dump(path,rows):
    with open(path,'w',newline='') as out:
        w=csv.DictWriter(out,list(rows[0]),lineterminator='\n')
        w.writeheader();w.writerows(rows)
def counted(path):
    data=path.read_bytes();pos=0
    while pos<len(data):
        n,=struct.unpack_from('>I',data,pos);pos+=4
        x=data[pos:pos+n];pos+=n
        assert len(x)==n
        yield x
def clip(data,size):
    while data:
        end=min(len(data),size)
        while end<len(data) and data[end]&192==128:end-=1
        yield data[:end]
        data=data[end:]
def prose(data):
    s=re.sub(r'(?ms)^['+'~'+chr(96)+r']{3}.*?^['+'~'+chr(96)+r']{3}[^\n]*','',data.decode())
    lines=[a.strip() for a in s.splitlines() if not a.lstrip().startswith(('#','|','>','-','*','!','[')) and len(a.strip())>=54]
    return '\n\n'.join(lines).encode()
def categorize(path):
    p=path.as_posix();name=path.stem
    if path.suffix=='.java':
        if name in ('CharacterTable','Llama3CharacterClasses'):return
        stem=re.sub('Test$','',name)
        coupled={'E2Encoder':'PackedEncoder','E2Parity':'PackedEncoder','Encoder':'PackedEncoder',
                 'VectorClasses':'VectorPlanes','Tokenizer':'Tokenizer','ProfileCheck':'Profile'}
        return 'Java',coupled.get(stem,stem)
    if path.suffix=='.py':
        if name in ('evidence','test_evidence'):return 'Python','evidence'
        if name in ('release','stage-release'):return 'Python','release'
        if 'oracle' in p:return 'Python','oracle'
        return 'Python',p
    if path.suffix=='.md' and name!='AGENTS':
        if p.startswith(('docs/design/','docs/research/','docs/concept/')):
            return 'Prose',p
        for prefix in ['qualification/releases','docs/implementation','docs/evaluation','docs/roadmap']:
            if p.startswith(prefix):return 'Markdown',prefix
        return 'Markdown',p

def grouped():
    sources=[];unique=set()
    for path in sorted(Path('pristine').rglob('*')):
        if not path.is_file():continue
        rel=path.relative_to('pristine')
        cat=categorize(rel)
        if not cat:continue
        domain,family=cat
        data=path.read_bytes()
        if domain=='Prose':data=prose(data)
        if not data or sha(data) in unique:continue
        unique.add(sha(data))
        sources.append([domain,domain+'|'+family,rel.as_posix(),data])
    # Connect derived files that share a substantial fraction of long lines.
    keys={g:g for _,g,_,_ in sources}
    def root(g):
        while g!=keys[g]:g=keys[g]
        return g
    before=[]
    for domain,g,path,data in sources:
        lines={a.strip() for a in data.splitlines() if len(a.strip())>=48}
        for q,old in before:
            n=len(old&lines)
            if n>=3 and n>=0.15*min(len(lines),len(old)):
                keys[root(g)]=root(q)
        before.append((g,lines))
    groups=defaultdict(set)
    for domain,g,_,_ in sources:groups[domain].add(root(g))
    holdout=set()
    for domain,names in sorted(groups.items()):
        ordered=sorted(names,key=key)
        holdout.update(ordered[:max(1,round(len(names)*0.2))])
    for domain,g,path,data in sources:
        yield domain,key(root(g)),key(path),data,('eval' if root(g) in holdout else 'fit')

def main():
    dev=Path(os.environ['DEV'])
    dest=Path('private/in'); dest.mkdir(exist_ok=True)
    Path('private/trace').mkdir(exist_ok=True)
    records=[];batches=[];extra=[];tests=[];manifest={}
    def add(data,ident,cohort,domain,depth,group,split,src):
        doc=key(ident); assert data.decode().encode()==data
        (dest/doc).write_bytes(data)
        records.append(dict(doc=doc,cohort=cohort,domain=domain,depth=depth,group=group,split=split,source=src,bytes=len(data)))
        batches.append(doc)
        return doc
    expected={4096:'5313cd306944ee66aeaaf7bd0ff1c59982fa422e7b617afe04f74d4f607ca2f2',
              32768:'7e017218fbb305b50fb845a8a2dc4c273976dfee40a8672bbd6d467590f59d9c'}
    prefix=[]
    for depth,n in [(4096,600),(32768,64)]:
        f=dev/(str(depth)+'-scored.docs')
        assert sha(f.read_bytes())==expected[depth]
        manifest[f.name]=expected[depth]
        labels=['Markdown']*(n//2)+['Java']*(n//2);random.Random(777+depth).shuffle(labels)
        subset=Counter()
        for j,(domain,data) in enumerate(zip(labels,counted(f),strict=True)):
            doc=add(data,f.name+'|'+str(j),'external',domain,'4K' if depth==4096 else '32K','unknown','eval','unknown')
            if subset[domain]<8:
                for style,pattern,delta in [('safe',rb'[A-Za-z] [A-Za-z]',1),('change',rb'[a-zA-Z]{7,}',4)]:
                    hit=min(re.finditer(pattern,data),key=lambda m:abs(m.start()+delta-len(data)//2))
                    cut=hit.start()+delta
                    pre=key(doc+style);(dest/pre).write_bytes(data[:cut]); extra.append(pre)
                    prefix.append(dict(doc=doc,pre=pre,case=style,cut=cut,domain=domain,depth=records[-1]['depth']))
                subset[domain]+=1
    seen=defaultdict(set); ids=defaultdict(set);src_hash=[]
    for domain,g,src,data,split in grouped():
        ids[split].add(g)
        src_hash.append(dict(source=src,group=g,split=split,domain=domain,bytes=len(data),sha256=sha(data)))
        for j,b in enumerate(clip(data,14233)):
            seen[split].add(sha(b))
            add(b,src+'|'+str(j),'grouped',domain,'4K' if len(b)>=14230 else 'short',g,split,src)
    assert not seen['fit']&seen['eval'] and not ids['fit']&ids['eval']
    fixture=Path('private/fixtures.json')
    manifest['fixtures.json']=sha(fixture.read_bytes())
    for lang,lines in json.loads(fixture.read_text()).items():
        for j,s in enumerate(lines):
            add(s.encode(),lang+str(j),'synthetic',lang,'short',key('parallel'),'eval',key(lang))
    cases=['','z','z'*32768,'aBCdefGHI_'*600,' \t \r\n\n'*32,'e\u0301 versus é','🧑🏽\u200d💻🐚',
           '<|begin_of_text|>A<|end_of_text|>B<|eot_id|>', 'X<|end_of_text|>Y']
    for j,s in enumerate(cases):
        nm=key('test'+str(j));(dest/nm).write_bytes(s.encode())
        tests.append(nm+(' special' if j==7 else ''))
    assert len(set(batches+extra))==len(batches+extra)
    dump('package/data.csv',records);dump('package/sources.csv',src_hash);dump('private/prefix.csv',prefix)
    def batches_for(seq,n,name):
        for i in range(0,len(seq),n):
            Path('private/'+name+('%03d'%(i//n))+'.list').write_text('\n'.join(seq[i:i+n])+'\n')
    batches_for(tests,10,'test');batches_for(batches[:600],100,'main');batches_for(batches[600:664],32,'long')
    batches_for(batches[664:],120,'other');batches_for(extra,32,'prefix')
    f=Path(os.environ['DEF'])
    manifest['definition.bin']=sha(f.read_bytes())
    assert manifest['definition.bin']=='d4b6fbfa3f2273b96f23eec8e449afa58885e73def20d85442d86d564bddfd2c'
    Path('package/inputs.json').write_text(json.dumps(manifest,indent=2)+'\n')
    print(Counter((r['cohort'],r['domain'],r['split']) for r in records))
if __name__=='__main__':main()
