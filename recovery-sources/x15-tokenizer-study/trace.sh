#!/bin/sh
set -eu
list=$1
name=$(basename "$list" .list)
"$JDK/bin/java" -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:-UsePerfData -XX:CICompilerCount=2 -Xms64m -Xmx768m -Duser.home="$HOME" -Djava.io.tmpdir="$TMPDIR" -Xlog:class+load=info:file=logs/"$name".classes -cp build/research Collect "$DEF" "$list" > logs/"$name".out
tail -1 logs/"$name".out
