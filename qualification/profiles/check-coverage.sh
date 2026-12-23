#!/bin/sh
# Local vocabulary-only replay. Run from the repository root after building the snapshot.
set -eu
llama=${LLAMA_SOURCE:?supply the built llama.cpp b12977 source directory}
lib="$llama/build/bin"
test "$(git -C "$llama" rev-parse --short=12 HEAD)" = 1579b0254527
src=qualification/profiles
jar=target/burrtoken-2.0.0-SNAPSHOT.jar
dir=$(mktemp -d "${TMPDIR:-/tmp}/burr-coverage.XXXXXXXX")
trap 'rm -rf "$dir"' EXIT
for tool in any attr dec pieces; do
    "${CXX:-c++}" -std=c++17 -I"$llama/include" -I"$llama/ggml/include" "$src/$tool.cpp" \
        -L"$lib" "-Wl,-rpath,$lib" -lllama -lggml -lggml-base -o "$dir/$tool-bin"
done
javac -cp "$jar" -d "$dir" "$src/ProfileCheck.java" "$src/GemmaReplay.java" "$src/CoverageReplay.java"
python3 -B "$src/corpus.py" /dev/null /dev/null "$dir/input"
set -- deepseek-llm deepseek-coder qwen35 mpt refact falcon starcoder llama-bpe gpt-2 qwen2 llama-3.2 qwen3 gpt-oss
if [ -n "${SMOLLM_JSON:-}" ]; then
    python3 -B "$src/smollm_fixture.py" "$SMOLLM_JSON" "$dir/smollm.gguf"
    set -- "$@" smollm
else
    echo "SmolLM2 omitted. Set SMOLLM_JSON to include the pinned vocabulary." >&2
fi
for name do
    case "$name" in
        smollm) model="$dir/smollm.gguf" ;;
        llama-3.2) model=${LLAMA32:?supply Llama 3.2 GGUF} ;;
        qwen3) model=${QWEN3:?supply Qwen3 GGUF} ;;
        gpt-oss) model=${GPT_OSS:?supply gpt-oss GGUF} ;;
        *) model="$llama/models/ggml-vocab-$name.gguf" ;;
    esac
    "$dir/attr-bin" "$model" > "$dir/attrs"
    "$dir/pieces-bin" "$model" > "$dir/pieces"
    for parse in 0 1; do
        "$dir/any-bin" "$model" "$dir/input" "$parse" > "$dir/ids$parse"
        for render in 0 1; do
            "$dir/dec-bin" "$model" "$dir/ids$parse" "$render" > "$dir/dec$parse$render"
        done
    done
    java -Xmx768m -Xss8m -cp "$jar:$dir" org.dynamisengine.burrtoken.CoverageReplay "$name" "$model" "$dir"
done
