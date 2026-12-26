cd "$(dirname $0)"; E=$(cd ..; pwd); JH=$(/usr/libexec/java_home -v 25); K=$E/kit-20261217t; C=$E/../.release-staging/dd58e78/burr-0.1.0-conformance.jar
P=$(python3 -c "import json;print(json.load(open('$K/ledger-check.json'))['profile'])")
rm -rf lab/out; $JH/bin/javac -proc:none --add-modules jdk.incubator.vector -nowarn -cp arms/H/tools:arms/H/classes:$K/e2/classes:$C -d lab/out lab/$1.java 2>&1 | grep -v "^Note\|warning" ; $JH/bin/java --add-modules jdk.incubator.vector -Xms512m -cp lab/out:arms/H/tools:arms/H/classes:$K/e2/classes:$C org.dynamisengine.burr.$1 data $P ${@:2}
