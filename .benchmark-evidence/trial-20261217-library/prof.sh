# Where one build spends its time. Usage: prof.sh BUILD default|keep WORKLOAD PASSES
cd "$(dirname $0)"; E=$(cd ..; pwd); JH=$(/usr/libexec/java_home -v 25); K=$E/kit-20261217t; C=$E/../.release-staging/dd58e78/burr-0.1.0-conformance.jar; S=/private/tmp/claude-501/s/588194736285/scratchpad
P=$(python3 -c "import json;print(json.load(open('$K/ledger-check.json'))['profile'])"); rm -f $S/q.jfr
$JH/bin/java -Xms512m -Xmx2g -XX:+UseG1GC --add-modules jdk.incubator.vector -XX:+UnlockDiagnosticVMOptions -XX:+DebugNonSafepoints -XX:StartFlightRecording=filename=$S/q.jfr,settings=profile -cp arms/$1/tools:arms/$1/classes:$C:$K/e2/classes org.dynamisengine.burr.LibScreen data $P $2 $3 $4 2>/dev/null | tail -1 | cut -c1-120
$JH/bin/jfr print --events jdk.ExecutionSample --stack-depth 14 $S/q.jfr > $S/q.txt
python3 - <<'PY'
import re,collections
t=open('/private/tmp/claude-501/s/588194736285/scratchpad/q.txt').read()
top=collections.Counter();line=collections.Counter();incl=collections.Counter()
for e in t.split('jdk.ExecutionSample')[1:]:
    f=re.findall(r'^\s+([\w.$]+)\(.*?\)\s+line: (\d+)',e,re.M)
    if not any('LibScreen' in x[0] for x in f):continue
    n=['.'.join(x[0].split('.')[-2:]) for x in f];top[n[0]]+=1
    # The innermost frame of the library itself
    own=next(((m,x[1]) for m,x in zip(n,f) if m.startswith(('PackedEncoder','VectorPlanes','Tokenizer'))),None)
    if own:line[own]+=1
    for m in set(n):incl[m]+=1
N=sum(top.values());print(N,'samples. Including callees:')
print('; '.join(f'{m.split(".")[-1]} {100*c/N:.0f}%' for m,c in incl.most_common(24)))
print('Lines: '+'; '.join(f'{m.split(".")[-1]}:{l} {100*c/N:.1f}%' for (m,l),c in line.most_common(30)))
PY
