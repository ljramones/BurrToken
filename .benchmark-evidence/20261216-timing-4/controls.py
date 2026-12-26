from verify import *
for kind in ('balanced','reverse','mixed'):
    t='cell_sha256\tblock\torder\tops\tns1\tns2\tns3\tns4\n'
    for k,x in enumerate(['BAAB','ABBA'] if kind=='reverse' else ['ABBA','BAAB'],1):
        t+=('b' if kind=='mixed' and k==2 else 'a')*64+f'\t{k}\t{x}\t1\t'+'\t'.join('2000' if i=='A' else '1000' for i in x)+'\n'
    f=D/(kind+'.tsv');f.write_text(t)
    run('pairs-'+kind,[java,'-cp',D/'classes','Score','pairs',f,'2'],kind!='mixed')
expected=json.loads((D/'e2/artifacts.json').read_text())
def validate(path,h):
    if sha(path.read_bytes())!=h:raise ValueError('wrong artifact')
validate(jars[0],expected[str(jars[0])])
try:validate(jars[1],expected[str(jars[0])])
except ValueError as e:(D/'negative-artifact.log').write_text(str(e))
else:raise RuntimeError('substitution not detected')
