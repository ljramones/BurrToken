# Compile the test programs for each named build.
cd "$(dirname $0)"; E=$(cd ..; pwd); JH=$(/usr/libexec/java_home -v 25); K=$E/kit-20261217t; C=$E/../.release-staging/dd58e78/burr-0.1.0-conformance.jar
for a in $@; do $JH/bin/javac -proc:none --add-modules jdk.incubator.vector -nowarn -cp arms/$a/classes:$K/e2/classes:$C -d arms/$a/tools Qualify.java LibScreen.java RepeatCount.java 2>/dev/null || echo "compile failed $a"; done
