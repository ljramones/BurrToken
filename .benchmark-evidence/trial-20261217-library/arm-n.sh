# Rebuild an arm from K with wait.py. Usage: arm-n.sh NAME
cd "$(dirname $0)"; rm -rf arms/$1; mkdir arms/$1; cp -R arms/${2:-K}/library arms/$1/library; python3 wait.py arms/$1/library || exit 1
JH=$(/usr/libexec/java_home -v 25); $JH/bin/javac -proc:none --release 25 --add-modules jdk.incubator.vector -d arms/$1/classes arms/$1/library/src/main/java/org/dynamisengine/burr/*.java 2>&1 | grep -v "warning\|incubating"; zsh tools.sh $1 && zsh ids.sh $1
