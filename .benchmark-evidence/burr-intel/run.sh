#!/bin/bash
# Check and time Burr on this Mac. Leave it alone while it runs. Usage: ./run.sh
cd "$(dirname "$0")" || exit 1
J="${JAVA_HOME:-$(/usr/libexec/java_home -v 25 2>/dev/null)}"
[ -x "$J/bin/java" ] || { echo "Install JDK 25 for Intel Macs (macOS x64) first, for example Temurin 25 or Azul Zulu 25."; exit 1; }
exec caffeinate -i "$J/bin/java" Run.java "$@"
