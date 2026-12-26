# Check every ID of each named build on both paths.
cd "$(dirname $0)"; E=$(cd ..; pwd); JH=$(/usr/libexec/java_home -v 25); K=$E/kit-20261217t; C=$E/../.release-staging/dd58e78/burr-0.1.0-conformance.jar
P=$(python3 -c "import json;print(json.load(open('$K/ledger-check.json'))['profile'])")
for a in $@; do for v in "--add-modules=jdk.incubator.vector" "-Dscalar=1"; do $JH/bin/java $v -cp arms/$a/tools:arms/$a/classes:$C:$K/e2/classes org.dynamisengine.burr.Qualify $K $P > ids-$a.log 2>&1 && echo "$a $(grep -o 'path [A-Z]*' ids-$a.log): $(grep -c match ids-$a.log) of 4 checks pass" || { echo "$a FAILED"; tail -5 ids-$a.log; }; done; done
