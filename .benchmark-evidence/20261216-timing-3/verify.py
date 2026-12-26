from prepare import *
import re
info=json.loads((D/'ledger-check.json').read_text())
lib=Path('.release-staging/dd58e78').resolve()
jars=[lib/'burr-0.1.0.jar',lib/'burr-0.1.0-conformance.jar']
classpath=':'.join(map(str,jars+[D/'e2/classes',D/'classes']))
modes=['REFERENCE','SCALAR','VECTOR']
java=Path(subprocess.check_output(['/usr/libexec/java_home','-v','25'],text=True).strip())/'bin/java'
flags=['-Xms512m','-Xmx2g','-XX:+UseG1GC','--add-modules','jdk.incubator.vector','-cp',classpath]
def command(mode,action,*more):
    return [java,*flags,'Measure',D,info['profile'],info['spans'],mode,action,*map(str,more)]
def run(name,args,ok=True):
    p=subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=240)
    with (D/(name+'.log')).open('xb') as f:f.write(p.stdout)
    print(name,p.returncode,p.stdout[:175].decode(errors='replace'),flush=True)
    assert (p.returncode==0)==ok
    return p.stdout.decode()
if __name__=='__main__':
    for mode in modes:
        run(mode,command(mode,'verify'))
        for stage in ['before','after']:
            run(mode+'-'+stage,[java,'-cp',D/'classes','Score','exact',D/'plan.tsv',D/'native.tsv',D/(mode+'.'+stage+'.tsv')])
    original=(D/'VECTOR.after.tsv').read_text().splitlines()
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
    args=command('SCALAR','verify');args[args.index(info['profile'])]=info['profile'][:-1]+'0'
    run('negative-definition',args,False)
    for order in ('ABBA','BAAB','mixed'):
        t='cell_sha256\tblock\torder\tops\tns1\tns2\tns3\tns4\n'
        for k,x in enumerate(['ABBA','BAAB'] if order=='mixed' else [order],1):
            t+=('a' if k==1 else 'b')*64+f'\t{k}\t{x}\t1\t'+'\t'.join('2000' if i=='A' else '1000' for i in x)+'\n'
        f=D/(order+'.tsv');f.write_text(t)
        run('pairs-'+order,[java,'-cp',D/'classes','Score','pairs',f,'2' if order=='mixed' else '1'],order!='mixed')
    print('all parity and scorer checks completed')
