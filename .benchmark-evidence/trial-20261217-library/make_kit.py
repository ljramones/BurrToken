"""Build the kit for the finished library from the armed backup, which stays untouched. Usage: make_kit.py NAME SOURCE START_JAR JAR COMMIT"""
import json,shutil,subprocess,sys,hashlib,os
from pathlib import Path
E=Path(__file__).resolve().parent.parent;T=Path(__file__).resolve().parent
name,source,start,jar,commit=sys.argv[1:];K=E/name;old=E/'kit-20261217t';source=Path(source)
assert not K.exists();os.umask(0o077)
GONE=('PACKED','SCALAR','REFERENCE','GIGATOKEN','TUETOKEN','HUGGINGFACE','negative-','native-')
DATA={'id.tsv','missing.tsv','digest.tsv','profile.tsv','policy.tsv','controls.py','java25.log'}
def skip(folder,names):
    top=Path(folder)==old
    return [n for n in names if n=='__pycache__' or n.startswith('MeasurePacked') or Path(folder).name=='classes' and Path(folder).parent.name=='external'
            or (top and (n.startswith(GONE) and n!='native-verify' or n in DATA)) or n in ('PackedParityTest.class','VectorPlanes.class') or n.startswith('PackedEncoder')]
shutil.copytree(old,K,ignore=skip,symlinks=True)
def edit(f,*pairs):
    p=K/f;s=p.read_text()
    for a,b in pairs:
        assert s.count(a)==1,(f,s.count(a),a[:90]);s=s.replace(a,b)
    p.write_text(s)

# The library jars, their sources and the timing program that uses only the public API.
L=K/'lib';(L/'classes').mkdir(parents=True)
shutil.copy(jar,L/'burr.jar');shutil.copy(start,L/'burr-start.jar')
shutil.copytree(source/'src/main/java',L/'src');shutil.copy(source/'pom.xml',L/'pom.xml')
(L/'SOURCE.txt').write_text(f'burr.jar: branch feature/packed-encoder at {commit}\nburr-start.jar: the same branch at 9db49c2, before the changes of 17 December\n')
shutil.copy(T/'MeasureLibrary.java',K/'MeasureLibrary.java')
JH=Path(subprocess.check_output(['/usr/libexec/java_home','-v','25'],text=True).strip())
staging=E.parent/'.release-staging/dd58e78/burr-0.1.0-conformance.jar';parity=E.parent/'qualification/scalar/ScalarParity.java'
subprocess.run([JH/'bin/javac','-proc:none','--release','25','-cp',f'{L/"burr.jar"}:{staging}','-d',L/'classes',K/'MeasureLibrary.java',parity],check=True)

edit('verify.py',
("""jars=[lib/'burr-0.1.0.jar',lib/'burr-0.1.0-conformance.jar']
classpath=':'.join(map(str,jars+[D/'e2/classes',D/'classes']))
BURR=['REFERENCE','SCALAR','PACKED','PACKEDVECTOR']
""","""# Every Burr arm is a packaged jar. Version 0.1.0 runs through its earlier timing program, the library through its public API.
conformance=lib/'burr-0.1.0-conformance.jar'
L=D/'lib'
def library(jar):return 'MeasureLibrary',[L/jar,conformance,L/'classes']
PROGRAM={'REFERENCE':('Measure',[lib/'burr-0.1.0.jar',conformance,D/'e2/classes',D/'classes']),'START':library('burr-start.jar'),
         'DEFAULT':library('burr.jar'),'DEFAULTSCALAR':library('burr.jar'),'KEEP':library('burr.jar')}
BURR=list(PROGRAM)
"""),
("""flags=[*heap,'--add-modules','jdk.incubator.vector','-cp',classpath]
""","""def javaflags(mode):
    # Without the Vector API module the library must choose its scalar path. The program checks which one it got.
    return [*heap,*([] if mode=='DEFAULTSCALAR' else ['--add-modules','jdk.incubator.vector']),'-cp',':'.join(map(str,PROGRAM[mode][1]))]
"""),
("""    \"\"\"Files that make up one external candidate.\"\"\"
""","""    \"\"\"Files that make up one candidate.\"\"\"
    if mode in BURR:return [f for p in PROGRAM[mode][1] for f in (sorted(p.rglob('*.class')) if p.is_dir() else [p])]+[D/'e2/definition.bin']
"""),
("""[java,*flags,'MeasurePacked' if mode.startswith('PACKED') else 'Measure',D,""","""[java,*javaflags(mode),PROGRAM[mode][0],D,"""),
("original=(D/'PACKEDVECTOR.after.tsv')","original=(D/'DEFAULT.after.tsv')"),
("args=command('SCALAR','verify')","args=command('DEFAULT','verify')"))
edit('timing.py',
("WORK={'4096-repeat':(512,128,256,1024),'32768-repeat':(64,16,32,128)","WORK={'4096-repeat':(512,128,512,1024),'32768-repeat':(128,16,128,128)"),
("# Repeated batches are longer, so the fastest encoders stay near a millisecond or more per interval.\n",
 "# Repeated batches are longer, so the fastest encoders stay near a millisecond or more per interval.\n"
 "# The repeated probes are two and four times longer than in the earlier kit, where short probes of Burr spread up to 17%.\n"
 "# The 32K repeated warm-up is twice as long, so that it includes the first garbage collection.\n"),
("D/'Measure.java',D/'MeasurePacked.java',","D/'Measure.java',D/'MeasureLibrary.java',*sorted(p for p in (D/'lib').rglob('*') if p.is_file()),"),
("flags=list(map(str,flags))","flags={m:list(map(str,javaflags(m))) for m in BURR}"),
("        if mode in ('VECTOR','PACKEDVECTOR') and r['kind']!='empty':require(r['vector']>0,'no vector coverage')\n",
 "        if mode in ('START','DEFAULT','KEEP'):require(r['vector']>0 and r['scalar']==r['reference']==0,'not the vector path')\n"
 "        if mode=='DEFAULTSCALAR':require(r['scalar']>0 and r['vector']==r['reference']==0,'not the scalar path')\n"))
edit('campaign.py',
("names={'REFERENCE':'burr-full','SCALAR':'burr-java25-scalar','PACKED':'burr-java25-packed-scalar','PACKEDVECTOR':'burr-java25-packed-vector',",
 "# burr-full names the build that is timed against itself. In this kit that is the finished library's default call.\n"
 "names={'DEFAULT':'burr-full','DEFAULTSCALAR':'burr-full-scalar','KEEP':'burr-full-remembering','START':'burr-9db49c2','REFERENCE':'burr-0.1.0',"),
("sorted({'REFERENCE'}|","sorted({'DEFAULT'}|"),
("cache_state='repeated prepared prompt' if w.endswith('repeat') else 'unseen documents, library caches kept within the process'",
 "cache_state=('repeated prepared prompt' if w.endswith('repeat') else 'unseen documents')+(', nothing kept between calls' if m in FORGETS else ', words kept within the process')"),
("def arms(w,a,b):","FORGETS=('DEFAULT','DEFAULTSCALAR','START','REFERENCE','NATIVE')\ndef arms(w,a,b):"),
("arms=arms(w,'REFERENCE','REFERENCE')","arms=arms(w,'DEFAULT','DEFAULT')"),
("'Measure.java','MeasurePacked.java',","'Measure.java','MeasureLibrary.java',"),
("'classes/MeasurePacked.class','classes/MeasurePacked$Texts.class',","*sorted(str(p.relative_to(D)) for p in (D/'lib').rglob('*') if p.is_file()),"),
("paths=[p for p in env['artifacts'] if p.endswith(('.class','.jar','.bin','/bin/java','libjvm.dylib')) and p not in outside]","paths=[str(p.resolve()) for p in software(m)]+runtime"),
("    outside={str(p.resolve()) for m in [*JVM,*PYTHON] for p in software(m)}\n",""),
("flags=env['flags'] if m in BURR","flags=env['flags'][m] if m in BURR"))
edit('brief.py',
("""NAMES = {'NATIVE': 'llama.cpp', 'REFERENCE': 'Burr 0.1.0', 'SCALAR': 'Burr scalar', 'VECTOR': 'Burr vector', 'PACKED': 'New scalar', 'PACKEDVECTOR': 'New vector',
""","""NAMES = {'NATIVE': 'llama.cpp', 'REFERENCE': 'Burr 0.1.0', 'DEFAULT': 'Burr', 'DEFAULTSCALAR': 'Burr scalar', 'KEEP': 'Burr keeping', 'START': 'Burr 9 a.m.',
"""))
edit('gate.py',
("runs on other documents, and its warm-up and batch sizes were set after unscored runs on these workloads.\n",
 "runs on other documents, and its warm-up and batch sizes were set after unscored runs on these workloads.\n"
 "In the afternoon of 17 December the packed encoder became the library. This kit times the packaged library, and its\n"
 "default call is the build timed against itself. The last changes were chosen on other documents (trial-20261217-library).\n"
 "Those documents now also warm up every tokenizer. None of them is scored. Unscored runs of this kit set the new\n"
 "warm-up and probe lengths. No limit below was changed.\n"),
("for m in ('REFERENCE',a,b)","for m in ('DEFAULT',a,b)"))
edit('review.py',("('E2Encoder','Tokenizer::','VectorClasses','Measure::')","('E2Encoder','Tokenizer::','PackedEncoder','VectorPlanes','Measure::','MeasureLibrary::')"))

art=json.loads((K/'e2/artifacts.json').read_text())
art={p:h for p,h in art.items() if not any(x in p for x in ('PackedEncoder','PackedParityTest','VectorPlanes'))}
for p in sorted(L.rglob('*')):
    if p.is_file():art['@KIT@/'+str(p.relative_to(K))]=hashlib.sha256(p.read_bytes()).hexdigest()
(K/'e2/artifacts.json').write_text(json.dumps(art,indent=1)+'\n')

# A broader warm-up for the new-text workloads, the same for every tokenizer. With the earlier warm documents Java met new
# kinds of characters while it was timed and compiled again. The development documents are added. None is ever scored.
import struct
def records(p):
    d=p.read_bytes();at=0
    while at<len(d):n=struct.unpack_from('>I',d,at)[0];yield d[at+4:at+4+n];at+=4+n
def lines(docs):return {l.strip() for x in docs for l in x.decode(errors='ignore').split('\n') if len(l.strip())>=20}
summary=json.loads((K/'unseen/summary.json').read_text())
summary['warm_up']='the first 256 or 32 documents of each warm set are from this seed. The rest are the development documents of 17 December, seed 777'
for depth in ('4096','32768'):
    warm=list(records(K/f'unseen/{depth}-warm.docs'));scored=list(records(K/f'unseen/{depth}-scored.docs'))
    more=[x for n in ('warm','scored') for x in records(T/f'data/unseen/{depth}-{n}.docs')]
    assert not set(warm+more)&set(scored)
    p=K/f'unseen/{depth}-warm.docs';p.write_bytes(b''.join(struct.pack('>I',len(x))+x for x in warm+more))
    own=lines(scored);share=len(lines(warm+more)&own)/len(own);assert share<.03
    summary['sets'][p.name]=dict(documents=len(warm+more),bytes=sum(map(len,warm+more)),sha256=hashlib.sha256(p.read_bytes()).hexdigest(),scored_lines_also_here_pct=round(100*share,2))
(K/'unseen/summary.json').write_text(json.dumps(summary,indent=1)+'\n')
for p in (K/'unseen').glob('*.ids'):p.unlink()
edit('Measure.java',('for(String name:List.of("4096-warm","4096-scored","32768-warm","32768-scored")){var t=texts(name);','int documents=0;for(String name:List.of("4096-warm","4096-scored","32768-warm","32768-scored")){var t=texts(name);documents+=t.text().length;'),('" unseen=1152 cases="','" unseen="+documents+" cases="'))
shutil.rmtree(K/'classes/Measure.class',ignore_errors=True)
subprocess.run([JH/'bin/javac','-proc:none','-nowarn','--release','25','--add-modules','jdk.incubator.vector','-cp',f'{E.parent/".release-staging/dd58e78/burr-0.1.0.jar"}:{staging}:{K/"e2/classes"}','-d',K/'classes',K/'Measure.java'],check=True,capture_output=True)

# Two groups. The first decides the release and takes four blocks. The second holds large, already known differences.
FIRST=[('NATIVE','DEFAULT'),('START','DEFAULT'),('DEFAULTSCALAR','DEFAULT'),('GIGATOKEN','KEEP'),('TUETOKEN','KEEP')]
SECOND=[('DEFAULT','KEEP'),('HUGGINGFACE','KEEP'),('REFERENCE','DEFAULT')]
routes=json.loads((E/'kit-20261217t-unseen/scope.json').read_text())['routes']
routes={k:v for k,v in routes.items() if not k.startswith('PACKED')}
routes.update(DEFAULT='Tokenizer.encode to int[], Vector API path, nothing kept between calls',DEFAULTSCALAR='Tokenizer.encode to int[], scalar path, nothing kept between calls',
    KEEP='TokenEncoder.encode to int[], Vector API path, words kept between calls',START='Tokenizer.encode to int[] of commit 9db49c2, Vector API path, nothing kept between calls',REFERENCE='Tokenizer.encode to int[] of version 0.1.0')
for kind in ('unseen','repeat'):
    w=['4096-'+kind,'32768-'+kind]
    scope=dict(workloads=w,groups=[[['E0',x,a,b] for x in w for a,b in g] for g in (FIRST,SECOND)],block_plans=[[4,2],[2,2],[4],[2]],routes=routes)
    (T/f'scope-{kind}.json').write_text(json.dumps(scope,indent=1)+'\n')
print('built',K.name)
