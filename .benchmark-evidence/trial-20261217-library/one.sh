# One reading. Usage: one.sh BUILD MODE WORKLOAD PASSES [JVM options]
cd "$(dirname $0)"; E=$(cd ..; pwd); JH=$(/usr/libexec/java_home -v 25); K=$E/kit-20261217t; C=$E/../.release-staging/dd58e78/burr-0.1.0-conformance.jar
P=$(python3 -c "import json;print(json.load(open('$K/ledger-check.json'))['profile'])")
$JH/bin/java -Xms512m -Xmx2g -XX:+UseG1GC --add-modules jdk.incubator.vector ${@:5} -cp arms/$1/tools:arms/$1/classes:$C:$K/e2/classes org.dynamisengine.burr.LibScreen data $P $2 $3 $4 2>/dev/null | tail -1 | cut -c1-90
