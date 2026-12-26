"""Compare library builds as PLAN.md describes. Every reading is a fresh process and the order rotates each round.

Usage: screen.py OUT.jsonl ROUNDS BUILD BUILD... [--only PATTERN]      The first build is the base and is read twice.
"""
import json,statistics as st,subprocess,sys
from pathlib import Path
HERE=Path(__file__).resolve().parent;E=HERE.parent;DATA=HERE/'data'
only=sys.argv[sys.argv.index('--only')+1] if '--only' in sys.argv else ''
args=sys.argv[1:sys.argv.index('--only')] if only else sys.argv[1:]
out,rounds,builds=Path(args[0]),int(args[1]),args[2:]
java=subprocess.check_output(['/usr/libexec/java_home','-v','25'],text=True).strip()+'/bin/java'
profile=json.loads((E/'kit-20261217t/ledger-check.json').read_text())['profile']
# (library mode, workload, path, passes). Forgetting encoders may see a document again. The remembering one may not.
CASES=[('default','4096-new','vector',1),('default','32768-new','vector',1),('default','4096-repeat','vector',6),('default','32768-repeat','vector',5),
    ('keep','4096-new','vector',1),('keep','32768-new','vector',1),('keep','4096-repeat','vector',12),('default','4096-new','scalar',1),('default','32768-new','scalar',1)]
def read(build,case):
    mode,work,path,passes=case
    cp=':'.join(map(str,[HERE/'arms'/build.rstrip('*')/'tools',HERE/'arms'/build.rstrip('*')/'classes',E/'kit-20261217t/e2/classes',E.parent/'.release-staging/dd58e78/burr-0.1.0-conformance.jar']))
    p=subprocess.run([java,'-Xms512m','-Xmx2g','-XX:+UseG1GC',*(['--add-modules','jdk.incubator.vector'] if path=='vector' else []),'-cp',cp,'org.dynamisengine.burr.LibScreen',str(DATA),profile,mode,work,str(passes)],capture_output=True,text=True)
    assert p.returncode==0,p.stderr[-500:]
    r=json.loads(p.stdout);assert r['path'].lower()==path,r
    return r
arms=[builds[0],builds[0]+'*',*builds[1:]];rows=[]
cases=[c for c in CASES if only in ' '.join(map(str,c))]
with out.open('x') as f:
    for k in range(rounds):
        order=arms[k%len(arms):]+arms[:k%len(arms)]
        if k//len(arms)%2:order.reverse()
        for case in cases:
            for build in order:
                r=dict(round=k,build=build,case=' '.join(case[:3]),**read(build,case));rows.append(r);print(json.dumps(r),file=f,flush=True)
for case in dict.fromkeys(r['case'] for r in rows):
    here=[r for r in rows if r['case']==case];assert len({r['ids'] for r in here})==1,'IDs differ: '+case
    by={b:[r for r in here if r['build']==b] for b in arms};base=by[arms[0]]
    two=[(a['mean']+b['mean'])/2 for a,b in zip(base,by[arms[1]])]
    same=[100*(a['mean']-b['mean'])/a['mean'] for a,b in zip(base,by[arms[1]])];half=len(same)//2 or 1
    noise=max(abs(st.median(same[:half])),abs(st.median(same[half:] or same)))
    print(f"{case}: base {st.median(two):.2f} us, p95 {st.median(r['p95'] for r in base):.2f}, {base[0]['bytes']} bytes. A against A: median {st.median(same):+.1f}%, noise {noise:.1f}%")
    for b in arms[2:]:
        save=[100*(a-r['mean'])/a for a,r in zip(two,by[b])]
        tail=100*(st.median(r['p95'] for r in by[b])/st.median(r['p95'] for r in base+by[arms[1]])-1)
        print(f"    {b:<3} {st.median(r['mean'] for r in by[b]):8.2f} us  saves {st.median(save):+5.1f}%  faster in {sum(x>0 for x in save)}/{len(save)}  p95 {tail:+.1f}%  bytes {100*(by[b][0]['bytes']/base[0]['bytes']-1):+.1f}%")
