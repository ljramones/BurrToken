#!/bin/sh
# From the repository root after building. Use only trusted GGUF and local library paths.
set -eu
model=${1:?supply a pinned Gemma, Mistral or LLaVA GGUF}
llama=${LLAMA_PREFIX:?set LLAMA_PREFIX to the llama.cpp installation}
ggml=${GGML_PREFIX:?set GGML_PREFIX to the ggml installation}
dir=$(mktemp -d "${TMPDIR:-/tmp}/burr-gemma.XXXXXXXX")
trap 'rm -rf "$dir"' EXIT
src=qualification/profiles
for tool in any attr dec pieces; do
    "${CXX:-c++}" -std=c++17 -I"$llama/include" -I"$ggml/include" "$src/$tool.cpp" \
        -L"$llama/lib" -L"$ggml/lib" -lllama -lggml "-Wl,-rpath,$llama/lib" "-Wl,-rpath,$ggml/lib" -o "$dir/$tool-bin"
done
runtime=target/burrtoken-2.0.0-SNAPSHOT.jar
javac -cp "$runtime" -d "$dir" "$src/ProfileCheck.java" "$src/GemmaReplay.java" "$src/SubwordReplay.java"
adapter=GemmaReplay
case "$model" in
    --unigram-fixture)
        adapter=SubwordReplay
        python3 -B "$src/unigram_fixture.py" "$dir"
        model="$dir/unigram.gguf" ;;
    --wordpiece)
        adapter=SubwordReplay
        model=${2:?supply the pinned WordPiece GGUF} ;;
esac
replay() {
    java -Xmx768m -cp "$runtime:$dir" org.dynamisengine.burrtoken."$adapter" "$model" "$dir" "$@"
}
python3 -B "$src/corpus.py" /dev/null /dev/null "$dir/input"
replay generate
"$dir/attr-bin" "$model" > "$dir/attrs"
"$dir/pieces-bin" "$model" > "$dir/pieces"
for parse in 0 1; do
    "$dir/any-bin" "$model" "$dir/input" "$parse" > "$dir/ids$parse"
    for render in 0 1; do
        "$dir/dec-bin" "$model" "$dir/ids$parse" "$render" > "$dir/dec$parse$render"
    done
done
replay
