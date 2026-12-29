# BurrToken 2.2.0

[Download v2.2.0](https://github.com/ljramones/BurrToken/releases/tag/v2.2.0) · [Install](../../../README.md#install) · [Release notes](../../../docs/roadmap/BurrToken-2.2.0.md) · [User guide](../../../docs/User-Guide.md#bert-model-inputs-experimental) · [SHA-256 checksums](SHA256SUMS)

The release source is `b3a919842c7521757266ad645e9fa2af1f741b75`. This record is a separate commit on top of it. Use JDK 25 and the Maven coordinates `org.dynamisengine:burrtoken:2.2.0`.

## Changes since 2.1.0

Version 2.2.0 adds two experimental features, demonstrated only for all-MiniLM-L6-v2:
- the publisher's Hugging Face WordPiece `tokenizer.json`, loaded with the reference's normalization under `burr.hf-wordpiece.v3`;
- fixed-width BERT model inputs through `Tokenizer.modelInputs()`.

The API change is additive, and every other identity is unchanged. A stored `burr.hf-wordpiece.v1` pin must be reviewed and replaced. The [release notes](../../../docs/roadmap/BurrToken-2.2.0.md) give the migration, rollback, scope, reference versions and open questions.

## Qualification on 29 December 2026

The reference is Hugging Face tokenizers 0.23.3, run serially and offline. Every count is per tokenizer file: the publisher's MiniLM `tokenizer.json` and its derived copy.

| Check | Result |
| --- | --- |
| [Staging](stage.json) | Two staging runs, from independent clean clones, made four clean offline builds that agreed on all three assets and `SHA256SUMS`. A third clean build ran the tests and produced the same runtime JAR. The release leak scan passed. |
| Unit tests | 195 passed with no failures, errors or skips. Three are new in BG6 and cover batch memory. |
| Unframed IDs | 3,209 of 3,209 frozen inputs in each of modes P, L and R. Held-out, diagnostic, special and probe sets: 43,345 of 43,345 per mode. The character vocabulary: 30,948 of 30,948. Malformed UTF-16: 24 of 24 refused in each run. |
| Unicode scan | 2,224,128 of 2,224,128 contexts. The full SHA-256 of each of the 272 candidate chunks, and of each chunk of a freshly regenerated oracle stream, was computed separately, and both equal BG2's pinned manifest. |
| Model inputs | 22,804 of 22,804 lines: 5,989 distinct cases or batch rows (62 batches) in modes P and L, each truncating and refusing. |
| Fresh unseen cases | 5,640 of 5,640 lines: 400 singles, 400 pairs each also swapped, and 24 batches with 396 rows. Built from seed `2026122906`, with no text found in any earlier input, and frozen with the reference outputs before any candidate ran. No failures. |
| Determinism | Byte-identical outputs from scalar, a repeat JVM, vector, `en-US` and `tr-TR`. |
| Regressions | 18 of 18 GGUF and native replays, 9 of 9 JSON profiles and 28 of 28 provenance checks gave the same logs as BG2. Six earlier families gave identical identities and IDs on 2.1.0 and 2.2.0. |
| Cross-check | Transformers 5.27.1 uses the same tokenizers backend, so this checks the call path, not the algorithm. On two loading routes, 15,086 of 15,160 truncating lines matched. The other 74 are pairs with an empty second text, which Transformers treats as having no pair. |
| Batch memory | All 32 runs of the [F1 probe](F1Probe.java) matched the fixed branch build. Repeated long rows stayed within 2 MiB of tenured heap up to 8,000 rows in a 64 MiB heap. Lists too large to fit were refused from their size alone. |
| Packaged consumer | An external Maven project installed the runtime into an empty local repository from the Maven archive, offline and in a path with spaces. It checked 15,160 model inputs and 8,899 unframed encodings against reference data. The portable conformance replay passed in scalar and vector JVMs. Both examples ran. All six corrupted downloads were refused. Removal and reinstall gave identical results. This was not a clean-machine test. |
| Negative controls | 21 of 21 altered pieces of evidence were detected, also under `python3 -O`. |

Every count above is in [qualification.json](qualification.json). To repeat the staging, use `scripts/stage-release.py` with the source revision above and a fresh output directory, then compare the result with `SHA256SUMS`. [`fresh_cases.py`](fresh_cases.py) regenerates the unseen inputs, and [`xcheck.py`](xcheck.py) runs the Transformers comparison. Both need a local MiniLM file.

## Performance

No 2.2.0 performance figures are claimed.
