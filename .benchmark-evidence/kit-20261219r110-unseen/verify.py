from prepare import *
import re
info=json.loads((D/'ledger-check.json').read_text())
lib=Path('.release-staging/dd58e78').resolve()
# 1.1.0 regression kit. DEFAULT is the scored X13 prototype's encodeUtf8, as the X13 companion kit's DIRECT arm.
# RELEASE is the staged BurrToken 1.1.0 jar's public encodeUtf8, through the same harness with 1.1.0 package names.
# Both start from the same documents as UTF-8 bytes. No external tokenizer runs in this kit.
conformance=lib/'burr-0.1.0-conformance.jar'
L=D/'lib'
PROGRAM={'DEFAULT':('MeasureLibrary',[L/'burrtoken-x13.jar',conformance,L/'classes']),
         'RELEASE':('MeasureRelease',[L/'burrtoken-1.1.0.jar',L/'burrtoken-1.1.0-conformance.jar',L/'classes-110'])}
BURR=list(PROGRAM)
JVM=[]
PYTHON={}
modes=BURR+JVM+list(PYTHON)
java=Path(subprocess.check_output(['/usr/libexec/java_home','-v','25'],text=True).strip())/'bin/java'
heap=['-Xms512m','-Xmx2g','-XX:+UseG1GC']
def javaflags(mode):
    # Without the Vector API module the library must choose its scalar path. The program checks which one it got.
    return [*heap,*([] if mode=='DEFAULTSCALAR' else ['--add-modules','jdk.incubator.vector']),'-cp',':'.join(map(str,PROGRAM[mode][1]))]
X=D/'external'
release=(Path('../split-work/release')).resolve()
historical=[release/'expresso-0.3.0/download-verify/expresso-inference-0.3.0.jar',release/'mlk-0.2.1/download-verify/dynamis-ml-kernels-gpu-0.2.1.jar']
# The virtual environment stays outside the kit. Every file of the loaded packages is hashed into the evidence.
VENV=Path('.benchmark-evidence/external-20261217t/venv').resolve()
SITE=VENV/'lib/python3.12/site-packages'
def package(name):return sorted(p for p in (SITE/name).rglob('*') if p.is_file() and '__pycache__' not in p.parts)
SHARED=[X/n for n in ('ranks.tsv','specials.tsv','tokenizer.json','definition.json','pattern.txt')]
def software(mode):
    """Files that make up one candidate."""
    if mode in BURR:return [f for p in PROGRAM[mode][1] for f in (sorted(p.rglob('*.class')) if p.is_dir() else [p])]+[D/'e2/definition.bin']
    if mode=='HISTORICAL':return [*historical,*sorted((X/'classes').glob('*.class'))]
    if mode=='JTOKKIT':return [X/'jtokkit-1.1.0.jar',*SHARED,*sorted((X/'classes').glob('*.class'))]
    return [(VENV/'bin/python').resolve(),X/'external.py',*SHARED,*package(PYTHON[mode]),*(package('numpy') if mode in ('GIGATOKEN','TUETOKEN') else []),*([X/'tuetoken.sb'] if mode=='TUETOKEN' else [])]
def command(mode,action,*more):
    tail=[action,*map(str,more)]
    if mode=='NATIVE':return [D/'native',M,D,*(tail if more else [action,'4096-repeat',1,1,1,1])]
    if mode in BURR:return [java,*javaflags(mode),PROGRAM[mode][0],D,info['profile'],info['spans'],mode,*tail]
    if mode in JVM:return [java,*heap,'-cp',':'.join(map(str,[X/'classes',X/'jtokkit-1.1.0.jar',*historical])),'MeasureExternal',D,X,info['profile'],info['spans'],mode,M,*tail]
    # tuetoken runs without network access and can write only to the kit, because it is new and little known.
    cage=['/usr/bin/env','TMPDIR='+str(X/'tmp'),'/usr/bin/sandbox-exec','-D','OUT='+str(D),'-f',X/'tuetoken.sb'] if mode=='TUETOKEN' else []
    return [*cage,VENV/'bin/python','-I','-B',X/'external.py',D,X,info['profile'],info['spans'],mode,*tail]
def run(name,args,ok=True):
    p=subprocess.run(list(map(str,args)),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=600)
    with (D/(name+'.log')).open('xb') as f:f.write(p.stdout)
    print(name,p.returncode,p.stdout[-175:].decode(errors='replace').strip(),flush=True)
    assert (p.returncode==0)==ok
    return p.stdout.decode()
if __name__=='__main__':
    run('native-reference',command('NATIVE','reference'))
    run('native-verify',command('NATIVE','verify'))
    for mode in modes:
        run(mode,command(mode,'verify'))
        for stage in ['before','after']:
            run(mode+'-'+stage,[java,'-cp',D/'classes','Score','exact',D/'plan.tsv',D/'native.tsv',D/(mode+'.'+stage+'.tsv')])
    original=(D/'DEFAULT.after.tsv').read_text().splitlines()
    for test in ('id','missing','digest','profile','policy'):
        lines=original.copy()
        if test=='missing':lines.pop()
        elif test=='id': lines[1]=lines[1].rsplit('\t',1)[0]+'\t9'
        else:
            c,h,y=lines[1].split('\t')
            if test=='digest':h=('0' if h[0]!='0' else '1')+h[1:]
            else:h=digest(c,info['profile']+('x' if test=='profile' else ''),'bos' if test=='policy' else 'raw',info['spans'],'')
            lines[1]='\t'.join([c,h,y])
        bad=D/(test+'.tsv');bad.write_text('\n'.join(lines)+'\n')
        run('negative-'+test,[java,'-cp',D/'classes','Score','exact',D/'plan.tsv',D/'native.tsv',bad],False)
    args=command('DEFAULT','verify');args[args.index(info['profile'])]=info['profile'][:-1]+'0'
    run('negative-definition',args,False)
    # Each external library must fail when its splitting rule takes one digit at a time.
    wrong=D/'negative';shutil.rmtree(wrong,ignore_errors=True);shutil.copytree(X,wrong/'external')
    for n in ('pattern.txt','definition.json','tokenizer.json'):
        p=wrong/'external'/n;t=p.read_text();assert t.count('{1,3}')==1;p.write_text(t.replace('{1,3}',''))
    for mode in [*JVM,*PYTHON]:
        scratch=wrong/mode;scratch.mkdir()
        for n in ('prompts','unseen','pinned.tsv','replay.tsv','native.tsv'):(scratch/n).symlink_to(D/n)
        args=[str(a) for a in command(mode,'verify')]
        at=args.index(str(D));args[at]=str(scratch);args[at+1]=str(wrong/'external')
        run('negative-splitter-'+mode,args,False)
    shutil.rmtree(wrong)
    print('all parity and scorer checks completed')
