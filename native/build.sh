#!/bin/sh
# Build libburrtoken, the BurrToken shared library, with GraalVM Native Image.
#
#   native/build.sh            build without the Vector API; the library uses the scalar encoder (the default)
#   native/build.sh --scalar   the same, stated explicitly
#   native/build.sh --vector   build with the incubating Vector API (incubating; see native/README.md)
#   native/build.sh -O2        choose native-image's optimization level: -Ob, -O1, -O2 or -O3 (default -O3)
#
# Set GRAALVM_HOME to a GraalVM for JDK 25 with native-image, or put its native-image on PATH. Extra
# native-image options can be given in NATIVE_IMAGE_OPTIONS, which native-image reads itself.
# The library and Native Image's generated headers go to target/native/<variant>/, with build-info.txt recording
# the native-image version and the exact command.
set -eu

variant=scalar
level=-O3
for arg in "$@"; do
    case "$arg" in
        --vector) variant=vector ;;
        --scalar) variant=scalar ;;
        -Ob|-O1|-O2|-O3) level=$arg ;;
        -h|--help) sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *) echo "build.sh: unknown option $arg (use --vector, --scalar or -Ob/-O1/-O2/-O3)" >&2; exit 2 ;;
    esac
done

root=$(cd "$(dirname "$0")/.." && pwd)
if [ -z "${GRAALVM_HOME:-}" ]; then
    if command -v native-image >/dev/null 2>&1; then
        GRAALVM_HOME=$(cd "$(dirname "$(command -v native-image)")/.." && pwd)
    else
        echo "build.sh: set GRAALVM_HOME to a GraalVM for JDK 25 (Homebrew: \$(brew --prefix graalvm)/libexec/graalvm.jdk/Contents/Home)" >&2
        exit 2
    fi
fi
[ -x "$GRAALVM_HOME/bin/native-image" ] || { echo "build.sh: no native-image in $GRAALVM_HOME/bin" >&2; exit 2; }

out="$root/target/native/$variant"
work="$root/target/native/work-$variant"
rm -rf "$out" "$work"
mkdir -p "$out" "$work/gen/org/dynamisengine/burr/cabi" "$work/classes"

# 1. The Java library, from the same sources as the jar.
(cd "$root" && JAVA_HOME="$GRAALVM_HOME" ./mvnw -q -DskipTests package)
version=$(sed -n '/<artifactId>burrtoken<\/artifactId>/{n;s/.*<version>\(.*\)<\/version>.*/\1/p;}' "$root/pom.xml")
jar="$root/target/burrtoken-$version.jar"
[ -f "$jar" ] || { echo "build.sh: missing $jar" >&2; exit 1; }

revision=$(git -C "$root" rev-parse --short=12 HEAD 2>/dev/null || echo unknown)
if [ "$revision" != unknown ] && [ -n "$(git -C "$root" status --porcelain 2>/dev/null)" ]; then revision="$revision-modified"; fi
cat > "$work/gen/org/dynamisengine/burr/cabi/BuildInfo.java" <<EOF
package org.dynamisengine.burr.cabi;

final class BuildInfo {
    static final String VERSION = "$version";
    static final String VARIANT = "$variant";
    static final String REVISION = "$revision";

    private BuildInfo() {}
}
EOF

# 2. The C entry points.
"$GRAALVM_HOME/bin/javac" --add-modules org.graalvm.nativeimage -cp "$jar" -d "$work/classes" \
    $(find "$root/native/src" "$work/gen" -name '*.java')

# 3. The shared library, for the portable CPU target, at -O3 unless another level was chosen. The vector build
#    adds the incubating Vector API module and turns on Native Image's Vector API support; without the module the
#    library chooses the scalar encoder.
set -- --shared "$level" -o "$out/libburrtoken" -cp "$jar:$work/classes" -H:+UnlockExperimentalVMOptions
if [ "$variant" = vector ]; then
    set -- "$@" --add-modules jdk.incubator.vector -H:+VectorAPISupport
fi
set -- "$@" -H:-UnlockExperimentalVMOptions
{
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "revision: $revision"
    echo "native-image: $GRAALVM_HOME/bin/native-image"
    "$GRAALVM_HOME/bin/native-image" --version | sed 's/^/  /'
    echo "NATIVE_IMAGE_OPTIONS: ${NATIVE_IMAGE_OPTIONS:-}"
    printf 'command: native-image'
    for a in "$@"; do printf ' %s' "$a"; done
    echo
} > "$work/build-info.txt"
"$GRAALVM_HOME/bin/native-image" "$@"
cp "$work/build-info.txt" "$out/"

# 4. On macOS, name the library @rpath/libburrtoken.dylib rather than this build folder, so a program finds it
#    through its own rpath wherever both are installed. Changing the name needs a fresh ad-hoc signature.
if [ "$(uname)" = Darwin ]; then
    install_name_tool -id @rpath/libburrtoken.dylib "$out/libburrtoken.dylib" 2>/dev/null
    codesign --force --sign - "$out/libburrtoken.dylib"
fi

# 5. The public header must agree with the one Native Image generated.
cp "$root/native/include/burrtoken.h" "$out/"
printf '#include "burrtoken.h"\n#include "libburrtoken.h"\n' > "$work/header-check.c"
cc -std=c11 -Wall -Werror -fsyntax-only -I"$out" "$work/header-check.c"

echo "Built $out:"
ls -l "$out" | sed 1d
