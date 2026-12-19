# BurrToken 1.0.0 release

Staged on 19 December 2026 from `d14cfca494f4a97f613650dc2bbde8c08cf3180f`. The reviewed local bytes are in `.release-staging/d14cfca/`, outside Maven’s clean directory.

| Asset | SHA-256 |
| --- | --- |
| Runtime · `org.dynamisengine:burrtoken:1.0.0` | `e246017d52746b9267e56561fd7375c681de3359ea8f8a7853ad1097fdb934be` |
| Test suite · `org.dynamisengine:burrtoken:jar:conformance:1.0.0` | `778ff06fb4ffce47673d100e6baa0acfc1f7c5b1d7af2a2b25930ba8eac9d3b8` |
| Maven archive · `burrtoken-1.0.0-maven.zip` | `d73e9dd726a897e48395010928b5b5ce278c1dff9cc884a8faa98d054f4f1abe` |

Temurin 25.0.4, Maven wrapper 3.9.4, Python 3.15.3 and macOS 27.0.1 arm64. The runtime needs only `java.base`. With `jdk.incubator.vector` it uses the Vector API path; without it, the scalar path, with the same IDs. [Notices](../../../src/main/resources/META-INF/NOTICE) · [Licence](../../../LICENSE)

## What changed since 0.2.0

- **New tokenizer families:** SmolLM2 (`smollm`), GPT-2 (`gpt-2`), Qwen3 (`qwen2`) and gpt-oss (`gpt-4o`). The tokenizer profile is now a value chosen from the model file's `tokenizer.ggml.pre` name. An unknown family is refused.
- **New package name:** the Java package and automatic module name are now `org.dynamisengine.burrtoken`, and the conformance suite is `org.dynamisengine.burrtoken.conformance`. Callers change their imports.
- **Unchanged:** the API, the token IDs and the tokenizer identity strings, such as `burr.llama31-bpe.v1:18dce9a1…`. A pinned identity still matches.
- **Missing bytes:** bytes that a vocabulary cannot represent are refused by default. `EncodeOptions.skipMissingBytes` drops them, as llama.cpp does.
- **Native Image:** small vector helpers in `VectorPlanes.trade` are written out in place. This lets Native Image compile them to vector instructions. JVM speed is unchanged.

## What was checked

- **Clean builds and scans:** two clean offline builds agreed on all bytes. The tracked-source home-path check and the recursive release leak scan passed. 30 JUnit tests passed.
- **Conformance on the staged bytes:** the staged runtime and conformance jars passed the conformance replay on the scalar and Vector API paths: 2,660 encodes, 5,320 decodes and 128,256 pieces per display mode. A definition pinned to the wrong identity was refused with `IDENTITY_MISMATCH`.
- **Maven archive:** it contains exactly the staged jars, with coordinates `org.dynamisengine:burrtoken:1.0.0`.
- **llama.cpp comparison:** all six tokenizers were compared with llama.cpp b12977 on both paths, at the release code (`52af4ce`, which differs from `d14cfca` only in documentation and the version number). Llama 3.1 8B and 3.2 1B, SmolLM2, GPT-2, Qwen3 0.6B and gpt-oss 20B were each checked on 8,848 encodes of 4,424 texts, plus decoding and streaming. Every comparison gave 0 differences.
- **Speed:** an unscored paired check on 19 December timed 1.0.0 against 0.2.0 on Llama 3.1. It used the scored new-text documents, 8 alternating rounds at 4K and 32K, on both paths. 1.0.0 was no slower: 2–3% faster on the Vector API path and within 1% on the scalar path. The scored new-text results of the night of 18 December, for the classes released as 0.2.0, are in the [README](../../../README.md#speed).
- **ExpressoInference qualification** (`qualification/release.py`): passed after publication; see below.

## Reproduce the staged result

As for [0.1.0](../0.1.0/README.md#reproduce-the-staged-result), with a Maven cache warmed once online:

```sh
./mvnw -Dmaven.repo.local="$MAVEN_CACHE" clean verify
python3 -B scripts/stage-release.py \
  --revision d14cfca494f4a97f613650dc2bbde8c08cf3180f \
  --output "$NEW_STAGE" --maven-cache "$MAVEN_CACHE" --leak-scanner "$LEAK_SCANNER"
cmp qualification/releases/1.0.0/SHA256SUMS "$NEW_STAGE/SHA256SUMS"
```

## Publication and download check

Published on 19 December 2026 as the GitHub release [v1.0.0](https://github.com/ljramones/BurrToken/releases/tag/v1.0.0). The annotated tag is on `d14cfca`, and `main` moved to the release record. The four files were downloaded into an empty folder outside the checkout:
- all four were byte-identical to the staged copy, and `SHA256SUMS` verified;
- the Maven archive's runtime and conformance jars, installed into an empty local Maven repository, were identical to the staged jars;
- the conformance replay passed from the installed jars on the scalar and Vector API paths.

## ExpressoInference qualification

On 19 December the full qualification command ran on the staged bytes in `.release-staging/d14cfca`. It used the same inputs as [0.1.0](../0.1.0/README.md#reproduce-the-staged-result): EI 0.3.0's released jar and pinned sources, the runner captures, Llama 3.1 8B Instruct Q4_K_M and the pinned llama.cpp b12977 CPU oracle. It read EI and DynamisGPU only through Git and changed nothing in either.

- An independent Maven consumer resolved the runtime and conformance jars from an empty repository and loaded 1.0.0.
- The fresh oracle output matched the frozen receipt: 2,660 encodes, 5,320 decodes, all 128,256 token pieces in both display modes, and end-of-generation IDs 128001, 128008 and 128009.
- All 4,224 IDs at 4K and all 32,896 IDs at 32K matched EI's ledgers.
- BurrToken passed the identity, ownership and concurrent-caller checks, and the packaged conformance replay.
- The altered-classifier negative control was detected. All 28 historical capture files verified.

The command at `d14cfca` stopped before these checks. Its manifest check reused the name `artifact` for each jar, so the Maven consumer received a zip file object instead of the artifact name. That bug arrived in 0.2.0, whose qualification was not run. Commit `cb0c3a5` fixes those two lines. The run used `release.py` with exactly that fix applied, and checked every other harness file against `d14cfca`. [Qualification report](qualification.json)
