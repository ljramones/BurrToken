#!/bin/sh
# Check a built libburrtoken: the Llama 3.1 conformance replay, many threads, and damaged files and bad arguments.
#
#   native/check/check-all.sh LLAMA_3.1_OR_3.2.gguf burrtoken-<version>-conformance.jar [--vector]
#
# The conformance jar is attached to every GitHub release. Scratch files go to target/native/check/.
set -eu

[ $# -ge 2 ] || { sed -n '2,6p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
model=$1
suite=$2
variant=scalar
[ "${3:-}" = --vector ] && variant=vector

root=$(cd "$(dirname "$0")/../.." && pwd)
lib="$root/target/native/$variant"
case "$(uname)" in Darwin) libfile=libburrtoken.dylib ;; *) libfile=libburrtoken.so ;; esac
[ -f "$lib/$libfile" ] || { echo "check-all.sh: build the library first: native/build.sh --$variant" >&2; exit 2; }
work="$root/target/native/check/$variant"
rm -rf "$work"
mkdir -p "$work"

echo "== conformance ($variant)"
python3 -I -B "$root/native/check/conformance.py" "$lib/$libfile" "$model" "$suite"

echo "== threads ($variant)"
cc -std=c11 -Wall -Werror -I"$root/native/include" "$root/native/check/threads.c" \
    -L"$lib" -lburrtoken -Wl,-rpath,"$lib" -lpthread -o "$work/threads"
"$work/threads" "$model"

echo "== damaged files and bad arguments ($variant)"
python3 -I -B "$root/native/check/robustness.py" "$lib/$libfile" "$model" "$work/robustness"
