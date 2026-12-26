"""Local-only provenance and trace audit. Keep paths and byte payloads private."""
from study import *
from collections import Counter
import re,tarfile,platform,stat
def audit():
    pin="d14cfca494f4a97f613650dc2bbde8c08cf3180f"
    tar=Path('base.tar')
    sources=0
    with tarfile.open(tar) as archive:
        assert archive.pax_headers['comment']==pin
        for f in archive:
            assert f.isdir() or f.isfile()
            if f.isdir():continue
            p=Path('pristine',f.name);r=Path('research',f.name)
            assert not p.is_symlink() and not r.is_symlink() and not r.samefile(p)
            assert p.stat().st_nlink==r.stat().st_nlink==1
            assert p.read_bytes()==archive.extractfile(f).read()
            assert (p.read_bytes()!=r.read_bytes())==(p.name=='PackedEncoder.java')
            sources+=1
    for root in ('pristine','research'):
        assert not any(p.is_symlink() or p.name=='.git' for p in Path(root).rglob('*'))
    assert len([p for p in Path('pristine').rglob('*') if p.is_file()])==sources
    assert len([p for p in Path('research').rglob('*') if p.is_file()])==sources+1
    origins=Counter();runs=[];cleanups=set()
    for f in sorted(Path('private').glob('*.list')):
        name=f.stem
        raw=Path('logs',name+'.classes').read_text().splitlines()
        log=Path('logs',name+'.out').read_text().splitlines()
        docs=f.read_text().splitlines()
        assert log[-1].startswith('PASS '+str(len(docs))+' ')
        assert len([a for a in log if a.endswith(' SCALAR')])==2
        cleanups.update(s.split()[1] for s in log if s.startswith('cleanup '))
        seen=set()
        for line in raw:
            m=re.search(r'\] (org\.dynamisengine\.burrtoken\.\S+|Bridge|Collect) source: (.*)$',line)
            if not m:continue
            cl,base=m.groups()
            if '$$Lambda' in cl or '/0x' in cl:continue
            which=Path(base).name
            assert which in ('pristine','research') and base=='file:'+str(Path('build',which).resolve())+'/'
            file=Path('build',which,cl.replace('.','/')+'.class')
            assert file.is_file()
            seen.add((which,cl))
        for side in ('pristine','research'):
            for cls in ('PackedEncoder','Tokenizer','TokenizerDefinition','TokenEncoder','EncodeOptions'):
                assert (side,'org.dynamisengine.burrtoken.'+cls) in seen
        assert ('research','org.dynamisengine.burrtoken.Trace') in seen
        origins.update(seen)
        runs.append(dict(batch=name,docs=len(docs),loaded_origins=len(seen),
                    native_cleanup=sum(s.startswith('cleanup ') for s in log),result='PASS'))
    classes=[]
    for file in sorted(Path('build').rglob('*.class')):
        side=file.parts[1];cl='.'.join(file.with_suffix('').parts[2:])
        classes.append(dict(origin='build/'+side,classname=cl,loaded_batches=origins[side,cl],sha256=sha(file.read_bytes())))
    dump('package/classes.csv',classes);dump('package/batches.csv',runs)
    ds=design();hist=Counter();clean=Counter()
    for r in ds:
        hist[r['split']]+=1
        if r['doc'] in cleanups:clean[r['split']]+=1
    inputs=json.loads(Path('package/inputs.json').read_text())
    for n,h in inputs.items():
        a=Path('private/fixtures.json') if n=='fixtures.json' else Path(os.environ['DEF']) if n=='definition.bin' else Path(os.environ['DEV'],n)
        assert sha(a.read_bytes())==h
    env=dict(pin=pin,tree='688e8f882b693fe4059467daf52cf4820932aa4c',tag='v1.0.0',
      tag_object='eec8c5ef8c468fa880a31164fe7e5bc4ce9821e6',
      record_commit='04f59404659c2de9ce20589921f08ade446e5855',
      archive_sha256=sha(tar.read_bytes()),export_files=sources,classes=len(classes),
      profile='burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3',
      policy='String RAW one BOS no parsed specials scalar',os=platform.system(),os_release=platform.release(),
      machine=platform.machine(),python=platform.python_version(),jdk=next(l for l in Path(os.environ['JDK'],'release').read_text().splitlines() if l.startswith('JAVA_RUNTIME_VERSION=')),
      batch_count=len(runs),traced=sum(r['docs'] for r in runs),samples=hist,native_cleanup=clean,
      plan_sha256=sha(Path('package/PLAN.md').read_bytes()))
    Path('package/environment.json').write_text(json.dumps(env,indent=2)+'\n')
    print(env['traced'],'encodes,',sources,'exported files,',len(classes),'classes')
if __name__=='__main__':audit()
