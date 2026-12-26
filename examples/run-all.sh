#!/bin/sh
# Build and run every example against one model and check that they print the same thing as the Java library.
#
#   examples/run-all.sh model.gguf             use target/native/scalar
#   examples/run-all.sh model.gguf --vector    use target/native/vector
#
# Build the library first with native/build.sh (and native/build.sh --vector for the vector check).
# Needs a C and C++20 compiler, Python 3, Go, Rust (cargo) and a Java 25 JDK. Outputs go to target/examples/.
set -eu

[ $# -ge 1 ] || { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
model=$1
variant=scalar
[ "${2:-}" = --vector ] && variant=vector
[ -f "$model" ] || { echo "run-all.sh: no model file $model" >&2; exit 2; }
model=$(cd "$(dirname "$model")" && pwd)/$(basename "$model")

root=$(cd "$(dirname "$0")/.." && pwd)
lib="$root/target/native/$variant"
case "$(uname)" in Darwin) libfile=libburrtoken.dylib ;; *) libfile=libburrtoken.so ;; esac
[ -f "$lib/$libfile" ] || { echo "run-all.sh: build the library first: native/build.sh --$variant" >&2; exit 2; }
out="$root/target/examples/$variant/$(basename "$model" .gguf)"
rm -rf "$out"
mkdir -p "$out/bin"

# Java on a JVM, the reference. The vector run adds the Vector API module, like the vector library.
java_home=${JAVA_HOME:-$(/usr/libexec/java_home -v 25 2>/dev/null || dirname "$(dirname "$(command -v java)")")}
version=$(sed -n '/<artifactId>burrtoken<\/artifactId>/{n;s/.*<version>\(.*\)<\/version>.*/\1/p;}' "$root/pom.xml")
jar="$root/target/burrtoken-$version.jar"
"$java_home/bin/javac" -cp "$jar" -d "$out/java" "$root/native/src/org/dynamisengine/burr/cabi/GgufTokenizer.java" \
    "$root/native/check/JavaReference.java"
vector=""
[ "$variant" = vector ] && vector="--add-modules jdk.incubator.vector"
"$java_home/bin/java" $vector -cp "$jar:$out/java" org.dynamisengine.burr.cabi.JavaReference "$model" \
    > "$out/java.txt" 2> "$out/java.log"

# C and C++.
cc -std=c11 -Wall -Wextra -Werror -I"$root/native/include" "$root/examples/c/example.c" \
    -L"$lib" -lburrtoken -Wl,-rpath,"$lib" -o "$out/bin/c-example"
"$out/bin/c-example" "$model" > "$out/c.txt"
c++ -std=c++20 -Wall -Wextra -Werror -I"$root/native/include" "$root/examples/cpp/example.cpp" \
    -L"$lib" -lburrtoken -Wl,-rpath,"$lib" -o "$out/bin/cpp-example"
"$out/bin/cpp-example" "$model" > "$out/cpp.txt"

# Python.
BURRTOKEN_LIB="$lib/$libfile" python3 -B "$root/examples/python/example.py" "$model" > "$out/python.txt"

# Go.
(cd "$root/examples/go" && CGO_LDFLAGS="-L$lib -Wl,-rpath,$lib" go build -o "$out/bin/go-example" .)
"$out/bin/go-example" "$model" > "$out/go.txt"

# Rust.
BURRTOKEN_LIB_DIR="$lib" cargo build --quiet --release --manifest-path "$root/examples/rust/Cargo.toml" \
    --target-dir "$root/target/examples/cargo-$variant"
"$root/target/examples/cargo-$variant/release/example" "$model" > "$out/rust.txt"

status=0
for language in c cpp python go rust; do
    if cmp -s "$out/java.txt" "$out/$language.txt"; then
        echo "$language: same output as the Java library"
    else
        echo "$language: DIFFERENT from the Java library"
        diff "$out/java.txt" "$out/$language.txt" | head -10
        status=1
    fi
done
echo "Outputs in $out"
exit $status
