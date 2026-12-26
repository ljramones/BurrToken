#!/bin/sh
# Supply absolute paths. This is a one-process-at-a-time offline replay.
set -eu
umask 077
: "$X15_PARENT" "$SNAPSHOT" "$FIXTURES" "$DEV" "$DEF" "$JDK" "$X15_GUARD" "$X15_MARKER"
src=$(CDPATH= cd -- "$(dirname "$0")" && pwd -P)
gate() {
    test -n "$X15_GUARD" && test -f "$X15_GUARD" && test -n "$X15_MARKER" || exit 50
    python3 -I -B "$X15_GUARD"
}
gate
dest=$(mktemp -d "$X15_PARENT"/burrtoken-replay.XXXXXXXX)
echo "New private destination $dest"
cd "$dest"
mkdir tmp home package private logs build
export TMPDIR="$dest/tmp" HOME="$dest/home"
cp "$src"/*.java "$src"/*.py "$src"/*.sh "$src"/PLAN.md package/
cp "$FIXTURES" private/fixtures.json
cp "$SNAPSHOT" base.tar
python3 -I -B - <<'PY'
from pathlib import Path
import tarfile, hashlib
def sha(p):return hashlib.sha256(Path(p).read_bytes()).hexdigest()
assert sha('base.tar')=='30db19e1296f8090f471a227e81b9c7d6dc8370460539f5a4aa3dd847e68d1dc'
assert sha('private/fixtures.json')=='846921eacc48e5ac1f73e3e1443f8247be78e682c21ed66fa8ce385b590bdf66'
with tarfile.open('base.tar') as a:
    assert a.pax_headers['comment']=='d14cfca494f4a97f613650dc2bbde8c08cf3180f'
    assert all(f.isfile() or f.isdir() for f in a)
    for p in ('pristine','research'):a.extractall(p,filter='data')
PY
step() { gate; script=$1; shift; python3 -E -s -B "package/$script" "$@"; }
step prepare.py
step instrument.py
step tests.py > package/unit.json
for side in pristine research; do gate; sh package/build.sh "$side"; done
for f in private/*.list; do gate; sh package/trace.sh "$f"; done
step study.py tests
step study.py fit
j=0
while [ "$j" -lt 695 ]; do step study.py score "$j"; j=$((j+25)); done
step study.py join
step prefix.py
step aggregate.py
step sensitivity.py
step audit.py
step verify.py
gate
for f in "$src"/*.csv "$src"/inputs.json "$src"/unit.json "$src"/instrumentation.patch; do
    cmp "$f" "package/$(basename "$f")"
done
echo "All count files and compiled class manifests reproduced"
