# BurrToken implementation status

**29 December 2026 · 2.2.0 release candidate (BG6), not published.** One source carries BG1–BG5: the experimental Hugging Face WordPiece route (`burr.hf-wordpiece.v3`) and BERT model inputs, demonstrated for all-MiniLM-L6-v2 only. A model-input batch now checks list sizes before reading any row and holds one row's pieces at a time. Additive API; every other identity is unchanged. See the [2.2.0 release notes](../roadmap/BurrToken-2.2.0.md).

**29 December 2026 · BG3–BG5, local branch `feature/bg3-bg5-model-inputs`, 2.2.0-SNAPSHOT, unreleased.** `Tokenizer.modelInputs()` prepares fixed-width BERT inputs (single sentences, pairs, batches) for experimental `tokenizer.json` WordPiece definitions with the validated BERT template. See the [compatibility notes](../roadmap/BurrToken-BG3-BG5-Model-Inputs.md). Encoding and identities are unchanged.

**28 December 2026 · BG2, local branch `feature/bg2-wordpiece-wp3`, 2.2.0-SNAPSHOT, unreleased.** The experimental JSON WordPiece route follows Hugging Face's `BertNormalizer` and `BertPreTokenizer` with the reference's own Unicode tables (generated `BertTables`), under the new schema `burr.hf-wordpiece.v3`. See the [compatibility notes](../roadmap/BurrToken-BG2-WordPiece.md). GGUF WordPiece and all other identities are unchanged.

**28 December 2026 · BG1, local branch `feature/bg1-wordpiece-wp1-wp2`, unreleased.** The experimental JSON WordPiece route loads publisher files that declare truncation and padding. It records them through `Tokenizer.provenance()` and never applies them. It also deletes control characters before mapping whitespace, under the new schema `burr.hf-wordpiece.v2`. See the [compatibility notes](../roadmap/BurrToken-BG1-WordPiece.md). GGUF WordPiece and all other identities are unchanged.

**23 December 2026 · 2.1.0.** Custom byte-level BPE definitions (no splitting, an application expression or a family's rules, optional NFC/NFD/NFKC/NFKD) and control-subset encoding, the capabilities NNJava's own encoder offered. Additive API; existing identities and IDs are unchanged. See the [user guide](../User-Guide.md#custom-definitions-and-control-subsets) and the [qualification record](../../qualification/releases/2.1.0/README.md).

**23 December 2026 · [2.0.0 user guide](../User-Guide.md).** Version 2.0.0 follows the public 1.0.0 release and the locally staged 1.1.0 build. The supported alignment contract refuses non-reversible mappings. The performance comparison is a separate follow-up under the [paired evaluation plan](../../bench/evaluation/2.0.0.md). Earlier readiness notes describe their dated snapshots.

**23 December 2026.** [2.0.0 release readiness review](../roadmap/BurrToken-2.0.0.md#release-readiness-review) at `aaf7d3a`. The 1.1.0 consumer replay passed on both runtime paths. Outstanding work includes a fresh Llama 3.1 file check, final artifact qualification and controlled performance evidence. Timing remains deferred and unscheduled.

**23 December 2026.** `EvidencePlanner.selectWithDiagnostics` explains mandatory selections, exchanges, utility gains, omitted group costs, remaining tokens and bounded search truncation. All four strategies preserved the rendering sequence in regression tests. The clean build passed 160 tests and packaged planning checks passed on three vocabularies.

**23 December 2026.** Opt-in `BOUNDED` tries exchanges beyond the 16-group exact limit with at most 256 extra candidate renderings. A 304-optional-group fixture improved from six to eight utility points while keeping required evidence. A separate counterexample documents the optimality limit. All 156 tests and the three packaged vocabulary planning checks passed.

**23 December 2026.** Opt-in `GREEDY_RECONSIDER` retries earlier omissions after the rendered prompt changes. It improved utility over GREEDY in one of 38 feasible invented cases and retained all first-pass groups. All 153 tests passed, along with packaged planning checks for Llama 3.2, Qwen3 and GPT-OSS.

**23 December 2026.** The evidence planner now reports when a previously rejected group fits after later selections. Across 39 invented budget cases, greedy matched exact utility in 34, exact won four and both refused one mandatory overflow. Independent subset enumeration confirmed every feasible exact selection and tie break.

**23 December 2026.** [2.0.0 development snapshot](../roadmap/BurrToken-2.0.0.md) builds on 1.1.0. BT-006 through BT-009 add eight experimental BPE profiles, exact count APIs, session buffer reuse and utility pruning for up to 16 optional groups. The earlier snapshot passed 70 Java tests and llama.cpp b13368 vocabulary checks for Gemma 3, Gemma 4, two Mistral variants and LLaVA. The subword snapshot passed 75 Java tests, two installed WordPiece vocabulary replays and an invented T5-format Unigram replay. Phi-3 whitespace rules have synthetic coverage. Offline GGUF loading passed 82 Java tests and matched manual definitions on ten installed files and one invented fixture. Experimental loading requires a catalog match or an independent caller pin. Automatic file and directory discovery now includes selected Hugging Face JSON profiles. The build passed 93 tests. The offline JSON replay matched 5,500 invented inputs, including selected Qwen, Tekken and Gemma pipelines. Two temporary JSON conversions from installed GGUF tables matched another 2,000 cases. Vendor JSON qualification remains open for these three families. Session ID reuse and unchanged-edit checks passed a clean 94-test build. Local consumer smoke checks preserved the LiteraryNLP gpt-oss refusal and matched the Llama and Qwen counts and four Tomoe examples. Consumer adoption remains open. BT-003 adds stable prefix reuse for selected byte-level profiles. The clean suite passed 99 tests. The default and Vector API JVM runs each matched 720 growing-prompt updates against fresh encoding on three installed vocabularies. Ordered String, UTF-8 and slice batches now support per-call worker limits. The clean suite passed 104 tests and batch results matched the 7,500 JSON replay inputs. Document streaming passed 110 Java tests and a 64 MiB generated corpus check with a 32 MiB heap and at most 32 outstanding documents. Token-aware document chunking adds overlap limits, sentence and paragraph preferences and original source ranges. The suite passed 117 tests with chunk checks on 750 assembled JSON replay documents and three installed GGUF vocabularies. Cited context assembly verifies the rendered prompt and maps overlapping evidence back to source ranges. The clean suite passed 123 tests. Assembly checks passed on 12 JSON profiles and three GGUF vocabularies. Incremental context assembly reuses exact planner counts across edits and rebuilds citations. The suite passed 128 tests including 160 edits compared with fresh assembly. Update checks passed on the same 12 JSON profiles and three GGUF vocabularies. Cross-model comparison checks raw String and UTF-8 input against pinned tokenizers and individual budgets. The clean suite passed 133 tests, with comparison replays on three GGUF vocabularies and 12 JSON profiles. Final token attribution distinguishes exclusive and shared tokens across prompt parts and source citations. The clean suite passed 138 tests. Three GGUF and eight JSON fixtures aligned exactly, and four JSON fixtures refused lossy alignment. The development coverage audit adds eight experimental GGUF pins and separate UTF-8 input path reporting. The clean build passed 140 tests. Native checks across 21 fixture runs matched 203,080 ID sequences and 406,160 decodes. Falcon parity requires lossy byte skipping. Command-R remains unqualified. Packed GPT-2 and SmolLM2 now accept direct UTF-8. The clean suite passed 144 tests. The two families matched 32,000 native ID sequences across scalar and vector runs. SmolLM2 preserved 1,834 strict refusals per run. Timing remains open. The 18-bit packed encoder now handles eligible Qwen2 and Qwen3 GGUF vocabularies with direct UTF-8. The clean suite passed 147 tests. Both modes matched 32,000 native Qwen ID sequences and 166,152 upper-range Java reference comparisons. Packed GPT-OSS passed 16,000 native ID comparisons and 279,536 upper-range comparisons across scalar and vector modes. The clean build passed 150 tests. All six tested packed GGUF fixtures accepted direct UTF-8 in both modes. Pinned b12977 qualification and performance measurements remain open.

**18 December 2026.** Burr 0.1.0 and BurrToken 0.2.0 are published as [GitHub releases](https://github.com/ljramones/BurrToken/releases). A fresh download of each was verified against its reviewed checksums. The repository was renamed from `ljramones/Burr` to `ljramones/BurrToken`; the old address redirects. The current plan is the [BurrToken roadmap](../roadmap/BurrToken-Roadmap.md). The [16 December checkpoint](#history--16-december-2026-checkpoint) below is kept as history.

## By version

| Version | Passed | Open | Next owner |
| --- | --- | --- | --- |
| Burr 0.1.0 (`org.dynamisengine:burr`) | • T0.1–T0.3, T1, T2 and T3.1 qualification on 16 December, at `dd58e78`.<br>• Larry's release decision, then publication on 18 December as release v0.1.0.<br>• A fresh download was byte-identical to the qualified staging. [Release record](../../qualification/releases/0.1.0/README.md) | • T0.4 CPU timing record (see below).<br>• EI 0.4.0's remaining release conditions and its publication (see 5x below). | EI's Claude session for 5x; Larry for timing windows and EI release approval |
| BurrToken 0.2.0 (`org.dynamisengine:burrtoken`) | • Published on 18 December as release v0.2.0 (tag on `109b7cc`).<br>• Its 19 class files are identical to the benchmarked build `2e2d35c`.<br>• Two identical builds; 22 unit tests; clean leak scan.<br>• The download was verified, and the Maven bundle installed into an empty repository. [Release record](../../qualification/releases/0.2.0/README.md) | • EI's full qualification command was not run for 0.2.0.<br>• No consumer has adopted it.<br>• The new-text half of the benchmark is still to be measured. | Burr for the benchmark; EI when Phase 5 changes its pin |
| BurrToken 1.0.0 | Released on 19 December (tag `v1.0.0`). Adds GPT-2, SmolLM2, Qwen3 and gpt-oss, which match llama.cpp on 4,424 texts, and renames the package to `org.dynamisengine.burrtoken`. An unscored paired check found Llama 3.1 no slower than 0.2.0. [Release record](../../qualification/releases/1.0.0/README.md) | • EI's own gates when it moves to 1.0.0. BurrToken's run of EI's qualification command passed on 19 December. | Burr |
| BurrToken 1.1.0 | Adds `encodeUtf8` on `Tokenizer` and `TokenEncoder`, and the failure unit `UTF8_INDEX`. The conformance suite gains `verifyUtf8`. Every family matches the String path with llama.cpp's IDs; Llama encodes the bytes directly. [Release record](../../qualification/releases/1.1.0/README.md) | • The speed check of the release port against the X13 prototype, if it was not completed before release (see the record). | Burr |
| T8 native library | A development build on the local branch `feature/native`. The conformance replay passed through its C interface | Everything in [T8](../roadmap/BurrToken-Roadmap.md#t8--native-compilation-and-distribution); nothing native is released | Burr |

Publication, download verification, adapter tests and consumer acceptance are separate steps, and each version has only the ones listed above.

## Consumers

**ExpressoInference.** EI's local branch `release/0.4.0` (`80cd27f`) and its 5x branch `p5x/burr-adapter` (`5061429`) both pin `org.dynamisengine:burr:0.1.0`. EI's installer pins the 0.1.0 Maven bundle by SHA-256 `32ccabd0…`, which matches the published file.

EI's own Phase 5x record on `release/0.4.0` covers three points:
- **Gates A–E.** On 16 December, Gates A–E passed on Burr 0.1.0's staged bytes. That includes the four live captures, byte-identical (28 of 28 files).
- **Approval.** Larry approved 5x for EI 0.4.0, subject to three conditions:
  1. Burr 0.1.0's published files must be byte-identical to the qualified staged files. Burr's download check met this on 18 December.
  2. The 0.4.0 release build must pass Gate C on its own jar.
  3. Gate E timing must be recorded under protocol v2.
- **Not yet done.** This repository has no record of conditions 2 and 3, and EI 0.4.0 has not been published.

Until then:
- The four live captures keep their original identities: 4K default, 4K fast exact, 32K default and 32K fast exact. See the [EI handoff](../roadmap/EI-5x-handoff.md).
- EI stays on Burr 0.1.0 through Phase 4.
- 5b-1 still needs EI Phase 4 and a qualified 5x, and EI keeps chat rendering in 5b-2.

**NNJava.** No NNJava branch uses BurrToken. T4 needs a named training workload, its dataset preparation and an exportable checkpoint. Nothing is qualified.

## Open items

- **T0.4 CPU timing.** The [T0 record](../../qualification/t0/README.md) still lists T0.4 as open. The scored benchmark of 17 December timed Burr 0.1.0 on 4K and 32K prompts, but it has not been reconciled with T0.4's prepared-workload procedure.
- **New-text benchmark.** Scored on the night of 18 December, after macOS background work had stopped the first attempts on 17 December. The README gives the results.
- **Release qualification.** The EI release-qualification command was not run for 0.2.0. It passed for 1.0.0 on 19 December, after a one-line fix to the script.

## Resume

From the repository root:
- `git status --short --branch`
- `shasum -a 256 -c docs/implementation/baseline.sha256`
- `./mvnw clean verify`

To check a release, download its assets and `SHA256SUMS` into an empty folder and run `shasum -a 256 -c SHA256SUMS`. Compare the result with the reviewed record under `qualification/releases/<version>/`.

## Governing documents

The concept, design, roadmap proposal, roadmap handoff and implementation commission are pinned by [`baseline.sha256`](baseline.sha256). The 16 December roadmap proposal is the historical baseline. The [current roadmap](../roadmap/BurrToken-Roadmap.md) records progress against it. [Concept](../concept/Burr-Concept.md) · [Design](../design/Burr-Design.md) · [Roadmap proposal](../roadmap/Burr-Roadmap.md) · [Roadmap handoff](../roadmap/Burr-Roadmap-Handoff.md) · [Commission](Burr-Codex-Commission.md)

## History · 16 December 2026 checkpoint

Kept as written on 16 December. Its next actions and the timing reservation it mentions are superseded by the sections above.

**16 December 2026.** Burr 0.1.0 passed standalone CPU qualification on `implementation/t0-t3` at `dd58e7885a6511bd92e77fe58eac11b5e7bacd76`. Later documentation commits record evidence for those bytes. The branch started at `main@69fe397` and preserved the existing extraction under `2a2f9c0`. The release, timing measurements and formal EI gates remain open.

### Checkpoint

| Item | Result and next action |
| --- | --- |
| T0.1–T0.3 · transfer and baseline | Passed. Released EI v0.3.0 at `ae37c7c` and llama.cpp b12977 matched. Both original text ledgers and all 28 stored capture files verified. [Callers, ownership and reproduction](../../qualification/t0/README.md) |
| T0.4 · CPU timing | Native baseline parity passed. The original-source 4,096- and 32,768-ID timing workloads were reconstructed and re-encoded exactly. Obtain Larry’s host window after the 14:25 benchmark, confirm an idle CI lane and run the two prepared commands under measurement protocol v2. [Preparation and procedure](../../qualification/t0/README.md#prepare-the-two-t04-timing-processes) |
| T1 · Java scalar runtime | Passed. Immutable definitions, expected-identity checks, independent digest vectors, explicit options, error positions and caller-owned results verified with the real checkpoint. [Contract](../../qualification/scalar/README.md) |
| T2 · streaming and conformance | Passed. Fresh native parity and packaged replay agreed. Recorded 37,754 streaming comparisons and six negative controls, including a classifier change detected at token index 40. [Results](../../qualification/releases/0.1.0/qualification.json) |
| T3.1 · staging | Passed. Two identical offline builds, home-path and leak checks, and an independent Java consumer using an empty Maven repository. [Checksums, notices, commands and destination](../../qualification/releases/0.1.0/README.md) |
| T3.2–T3.3 · release decision and public resolution | Pending. Complete T0.4, present these exact staged bytes to Larry, then publish and verify the actual download if approved. |
| EI 5x · adoption | Claude owns the adapter and formal Gates A–E. Released EI independently reproduced both ledgers. Candidate adapter `122bdfc` passed 18 CPU tests and llama.cpp parity against the earlier snapshot. After verified T3, pin the published bundle, run an empty six-bundle install and qualify one EI commit. [Receipt keys, evidence and remaining checks](../roadmap/EI-5x-handoff.md) |

Gate C has four pending live comparisons: 4K default, 4K fast exact, 32K default and 32K fast exact. They require Larry’s go and the GPU lock. Use the original four captures and bind each comparison to its verified prefill IDs. Keep EI v0.3.0 as the rollback release. Phase 4 and Larry’s separate 5x decision remain prerequisites for 5b-1.

### Resume

From the repository root, run `git status --short --branch` and `(cd .release-staging/dd58e78 && shasum -a 256 -c SHA256SUMS)`. Compare that inventory with the [reviewed inventory](../../qualification/releases/0.1.0/SHA256SUMS). A fresh checkout can reproduce the identical artifacts from the tested commit using the release instructions. For a portable development check, run `./mvnw clean verify`.

After T3, give 5x priority. T4 needs a named NNJava training workload, its dataset preparation and an exportable checkpoint. Run that workload’s single/batch encoding, packing, mask, position, label, reload and export comparisons. T5 starts with a consumer-requested profile and independent oracle. T6 and T7 wait for EI Phase 7 and Phase 7b respectively. The first checks are equivalence after edits for T6 and residual-cost measurements with predeclared criteria for T7. [Roadmap](../roadmap/Burr-Roadmap.md)

### Governing documents

The concept and roadmap were reconciled at `217d06a`. The design was introduced at `482b1a2`. The roadmap handoff is proposal 0.1, and the implementation commission is revision 1. Run `shasum -a 256 -c docs/implementation/baseline.sha256` from the repository root to verify the files. [Concept](../concept/Burr-Concept.md) · [Design](../design/Burr-Design.md) · [Roadmap handoff](../roadmap/Burr-Roadmap-Handoff.md) · [Commission](Burr-Codex-Commission.md)
