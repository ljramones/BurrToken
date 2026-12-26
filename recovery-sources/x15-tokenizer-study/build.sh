#!/bin/sh
set -eu
which=$1
case "$which" in
 pristine) set -- package/Bridge.java ;;
 research) set -- package/Bridge.java package/Collect.java ;;
 *) exit 1;;
esac
mkdir -p build/"$which"
"$JDK/bin/javac" -J-XX:ActiveProcessorCount=1 -J-XX:+UseSerialGC -J-XX:-UsePerfData -J-Xmx512m -J-Duser.home="$HOME" -J-Djava.io.tmpdir="$TMPDIR" --add-modules jdk.incubator.vector --release 25 -proc:none -encoding UTF-8 -d build/"$which" "$which"/src/main/java/org/dynamisengine/burrtoken/*.java "$@"
