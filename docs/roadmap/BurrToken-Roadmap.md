# BurrToken roadmap

**23 December 2026 · [2.0.0 user guide](../User-Guide.md).** Version 2.0.0 follows the public 1.0.0 release and the locally staged 1.1.0 build. The supported alignment contract refuses non-reversible mappings. The performance comparison is a separate follow-up under the [paired evaluation plan](../../bench/evaluation/2.0.0.md). Earlier readiness notes describe their dated snapshots.

**23 December 2026.** [2.0.0 release readiness review](BurrToken-2.0.0.md#release-readiness-review) at `aaf7d3a`. The 1.1.0 consumer replay passed on both runtime paths. Outstanding work includes a fresh Llama 3.1 file check, final artifact qualification and controlled performance evidence. Timing remains deferred and unscheduled.

**23 December 2026.** `EvidencePlanner.selectWithDiagnostics` explains mandatory selections, exchanges, utility gains, omitted group costs, remaining tokens and bounded search truncation. All four strategies preserved the rendering sequence in regression tests. The clean build passed 160 tests and packaged planning checks passed on three vocabularies.

**23 December 2026.** Opt-in `BOUNDED` tries exchanges beyond the 16-group exact limit with at most 256 extra candidate renderings. A 304-optional-group fixture improved from six to eight utility points while keeping required evidence. A separate counterexample documents the optimality limit. All 156 tests and the three packaged vocabulary planning checks passed.

**23 December 2026.** Opt-in `GREEDY_RECONSIDER` retries earlier omissions after the rendered prompt changes. It improved utility over GREEDY in one of 38 feasible invented cases and retained all first-pass groups. All 153 tests passed, along with packaged planning checks for Llama 3.2, Qwen3 and GPT-OSS.

**23 December 2026.** The evidence planner now reports when a previously rejected group fits after later selections. Across 39 invented budget cases, greedy matched exact utility in 34, exact won four and both refused one mandatory overflow. Independent subset enumeration confirmed every feasible exact selection and tie break.

**23 December 2026.** [2.0.0 development snapshot](BurrToken-2.0.0.md) builds on 1.1.0. BT-006 through BT-009 add eight experimental BPE profiles, exact count APIs, session buffer reuse and utility pruning for up to 16 optional groups. The earlier snapshot passed 70 Java tests and llama.cpp b13368 vocabulary checks for Gemma 3, Gemma 4, two Mistral variants and LLaVA. The subword snapshot passed 75 Java tests, two installed WordPiece vocabulary replays and an invented T5-format Unigram replay. Phi-3 whitespace rules have synthetic coverage. Offline GGUF loading passed 82 Java tests and matched manual definitions on ten installed files and one invented fixture. Experimental loading requires a catalog match or an independent caller pin. Automatic file and directory discovery now includes selected Hugging Face JSON profiles. The build passed 93 tests. The offline JSON replay matched 5,500 invented inputs, including selected Qwen, Tekken and Gemma pipelines. Two temporary JSON conversions from installed GGUF tables matched another 2,000 cases. Vendor JSON qualification remains open for these three families. Session ID reuse and unchanged-edit checks passed a clean 94-test build. Local consumer smoke checks preserved the LiteraryNLP gpt-oss refusal and matched the Llama and Qwen counts and four Tomoe examples. Consumer adoption remains open. BT-003 adds stable prefix reuse for selected byte-level profiles. The clean suite passed 99 tests. The default and Vector API JVM runs each matched 720 growing-prompt updates against fresh encoding on three installed vocabularies. Ordered String, UTF-8 and slice batches now support per-call worker limits. The clean suite passed 104 tests and batch results matched the 7,500 JSON replay inputs. Document streaming passed 110 Java tests and a 64 MiB generated corpus check with a 32 MiB heap and at most 32 outstanding documents. Token-aware document chunking adds overlap limits, sentence and paragraph preferences and original source ranges. The suite passed 117 tests with chunk checks on 750 assembled JSON replay documents and three installed GGUF vocabularies. Cited context assembly verifies the rendered prompt and maps overlapping evidence back to source ranges. The clean suite passed 123 tests. Assembly checks passed on 12 JSON profiles and three GGUF vocabularies. Incremental context assembly reuses exact planner counts across edits and rebuilds citations. The suite passed 128 tests including 160 edits compared with fresh assembly. Update checks passed on the same 12 JSON profiles and three GGUF vocabularies. Cross-model comparison checks raw String and UTF-8 input against pinned tokenizers and individual budgets. The clean suite passed 133 tests, with comparison replays on three GGUF vocabularies and 12 JSON profiles. Final token attribution distinguishes exclusive and shared tokens across prompt parts and source citations. The clean suite passed 138 tests. Three GGUF and eight JSON fixtures aligned exactly, and four JSON fixtures refused lossy alignment. The development coverage audit adds eight experimental GGUF pins and separate UTF-8 input path reporting. The clean build passed 140 tests. Native checks across 21 fixture runs matched 203,080 ID sequences and 406,160 decodes. Falcon parity requires lossy byte skipping. Command-R remains unqualified. Packed GPT-2 and SmolLM2 now accept direct UTF-8. The clean suite passed 144 tests. The two families matched 32,000 native ID sequences across scalar and vector runs. SmolLM2 preserved 1,834 strict refusals per run. Timing remains open. The 18-bit packed encoder now handles eligible Qwen2 and Qwen3 GGUF vocabularies with direct UTF-8. The clean suite passed 147 tests. Both modes matched 32,000 native Qwen ID sequences and 166,152 upper-range Java reference comparisons. Packed GPT-OSS passed 16,000 native ID comparisons and 279,536 upper-range comparisons across scalar and vector modes. The clean build passed 150 tests. All six tested packed GGUF fixtures accepted direct UTF-8 in both modes. Pinned b12977 qualification and performance measurements remain open.

**Current roadmap · 18 December 2026**

This is the working plan. The [16 December proposal](Burr-Roadmap.md) is the historical baseline. It is pinned by checksum in [`baseline.sha256`](../implementation/baseline.sha256), and its [PDF](Burr-Roadmap.pdf) is kept with it. Its detailed entry conditions, acceptance tests and exit criteria for T0–T7, 5x and Gates A–E still apply unchanged. This page adds status, records what has been delivered and adds T8. For progress and evidence by version, see the [implementation status](../implementation/STATUS.md).

## Stages

Status as of 18 December 2026. "Local" means a branch that has not been pushed.

| Stage | Owner | Depends on | Status | Evidence |
| --- | --- | --- | --- | --- |
| T0 · Freeze the reference | Burr and EI | A qualified EI commit | T0.1–T0.3 passed. T0.4 CPU timing record still open | [T0 record](../../qualification/t0/README.md) |
| T1 · Scalar runtime | Burr | T0 | Passed, 16 December | [Contract](../../qualification/scalar/README.md) |
| T2 · Streaming and independent parity | Burr | T1 | Passed, 16 December | [Qualification report](../../qualification/releases/0.1.0/qualification.json) |
| T3 · Release | Burr; Larry approves | T2 | Done. Burr 0.1.0 published 18 December; download verified | [0.1.0 release record](../../qualification/releases/0.1.0/README.md) |
| 5x · Adopt in EI | EI | T3 and EI's own prerequisites | EI records Gates A–E passed on Burr 0.1.0's staged bytes and a conditional approval for EI 0.4.0, both 16 December. EI 0.4.0 is not yet published | [EI handoff](EI-5x-handoff.md); EI `release/0.4.0` roadmap, Phase 5x row |
| 5b-1 · Committed streaming | EI | EI Phase 4 and qualified 5x | Not started. EI Phase 4 is not yet complete | EI roadmap |
| 5b-2 · Chat rendering | EI | EI Phase 5 | EI keeps chat rendering | EI roadmap |
| T4 · One NNJava workload | Burr and NNJava | T3 and a named NNJava training workload | Not started. NNJava does not use BurrToken yet, and nothing is qualified | None |
| T5 · More profiles | Burr, with each requesting consumer | A consumer's request and an independent oracle | Released in 1.0.0, 19 December: GPT-2, SmolLM2, Qwen3 and gpt-oss | [T5 below](#t5--more-profiles) |
| T6 · Incremental encoding | Burr and EI | EI Phase 7 and qualified full encoding | Waiting for EI Phase 7 | None |
| T7 · Measured speed work | Burr and EI | EI Phase 7b, after T6 | Waiting for EI Phase 7b. T7.1 not measured. Speed work already delivered in 0.2.0 is recorded separately below | [Delivered in 0.2.0](#delivered-in-020-separately-from-t7) |
| T8 · Native compilation and distribution | Burr | A verified release | Started 18 December as development work (branch `feature/native`). Nothing native is released | [T8 below](#t8--native-compilation-and-distribution) |

The order of dependencies is unchanged:
- 5b-1 still needs EI Phase 4 and a qualified 5x.
- EI keeps chat rendering in 5b-2.
- T4 needs NNJava's named workload.
- T5 needs a consumer's request.
- T6 needs EI Phase 7.
- T7 needs EI Phase 7b.
- T8 adds no condition to EI 5x, 5b-1 or the next tokenizer-profile release.

## Releases and consumers

| Version | Contents | State on 19 December 2026 | Consumer |
| --- | --- | --- | --- |
| Burr 0.1.0 (`org.dynamisengine:burr`) | The qualified Llama 3.1 release | Published as GitHub release v0.1.0 (tag on `dd58e78`). A fresh download was byte-identical to the qualified staging | EI 0.4.0 pins it, from Phase 4 until Phase 5 |
| BurrToken 0.2.0 (`org.dynamisengine:burrtoken`) | The packed encoder and the Vector API path. Llama 3.1 and 3.2 only | Published as GitHub release v0.2.0 (tag on `109b7cc`). Download verified. EI's full qualification was not run | No consumer has adopted it yet |
| BurrToken 1.0.0 | Profiles: SmolLM2, GPT-2, Qwen3, gpt-oss. Package renamed to `org.dynamisengine.burrtoken` | Released 19 December as GitHub release v1.0.0. Download verified; EI's qualification command passed | Planned for EI Phase 5 and NNJava T4 |
| BurrToken 1.1.0 | `encodeUtf8`: encoding directly from UTF-8 bytes, and its conformance checks | Staged locally. Reviewed by Astra on 19 December | NNJava corpora, native bindings |
| BurrToken 1.x | Qwen3 on the fast path, larger vocabularies; then SentencePiece (Gemma 3, Mistral) | Planned | EI Phase 6, then 10 |

**EI's plan, agreed with Larry on 17 December 2026:**
- EI 0.4.0, Phase 4 and 5b-1 stay on Burr 0.1.0.
- On 19 December Larry made 1.0.0 the default: when Phase 5 opens, EI moves to 1.0.0, changing its imports and artifactId.
- Phase 6 needs later 1.x releases.

Each move needs a new pin and EI's gates rerun. Each release needs Larry's approval. Nothing goes to Maven Central this month.

## Delivered in 0.2.0, separately from T7

These came from library work on 17 December, ahead of EI Phase 7b. They are not a T7 result.

- **Packed encoder.** It finds whole pieces with one comparison, hashes with a well-spread key and uses a packed merge table. It has a Vector API classification kernel and a scalar fallback that gives the same IDs. `Tokenizer.encode` uses it and keeps nothing between calls.
- **Remembering encoder.** `newEncoder()` returns a `TokenEncoder` that remembers words until `clear()`. It belongs to one caller and one session.
- **Shared word table.** `newEncoder(WordTable)` shares remembered words between encoders within one trusted job, such as bulk corpus preparation. It must not span users or sessions.
- **Evidence.** In the scored benchmark of 17 December, on a repeated prompt, `encode` took 40 µs at 4K and 232 µs at 32K, and the remembering encoder 14 µs and 121 µs. The new-text half was interrupted, and its rerun is scheduled for the night of 18 December. The shared word table was not part of the scored run. See the [README](../../README.md#speed) and the [research note](../research/Burr-Packed-Encoder.md).

What T7 still requires:
- **T7.1:** the residual tokenization cost inside EI after T6, measured in EI's Phase 7b workload.
- **T7.2–T7.4:** each proposed change judged against a predeclared EI workload and criterion, before any consumer depends on it.

The 0.2.0 work satisfies none of these. Its packed encoder and Vector API path are candidates that T7 can evaluate.

## T5 · More profiles

A profile is added only when a consumer needs it, and it is qualified against its own oracle. The family survey of 17 December found that one general design copied from the pinned llama.cpp matched llama.cpp exactly on 16 vocabularies, byte-level BPE and SentencePiece alike. So adding a family is mostly data, and speed can follow where a consumer needs it.

- **1.0.0** (released 19 December) makes the profile a value and adds GPT-2, SmolLM2, Qwen3 (`qwen2`) and gpt-oss (`gpt-4o`).
  - All four match llama.cpp exactly on 4,424 texts. So do Llama 3.2 and Llama 3.1, which keeps its identity.
  - Bytes that the vocabulary cannot represent are refused by default. EI can ask for llama.cpp's behaviour, which drops them.
  - An unscored paired check found Llama 3.1 no slower than 0.2.0. EI's qualification runs when it moves to 1.0.0.
- **2.0.0 development** covers the earlier 0.4.0 proposal for packed Qwen rules and 18-bit IDs. Packed Llama compatibility checks remain part of qualification.
- **0.5.0** adds a separate SentencePiece encoder. Build the correct reference version first.
- **Identity.** Each profile gets its own schema name beside `burr.llama31-bpe.v1`, which never changes meaning.

**Exit per profile:** unchanged from the [baseline](Burr-Roadmap.md#t5--add-only-the-profiles-consumers-require).

## T8 · Native compilation and distribution

**Objective.** Reduce process start-up time and host memory for standalone deployments while preserving the following:
- the Java 25 library;
- exact tokenization;
- explicit cache ownership.

T8 can begin from any verified release, independently of T4–T7. It adds no condition to EI 5x, 5b-1 or the next tokenizer-profile release. The Java library remains the default and the reference.

| Milestone | Deliverable and evidence | Status, 18 December 2026 |
| --- | --- | --- |
| T8.1 · Compatibility | Pin the GraalVM edition, JDK build, platform, toolchain and flags. Review Vector API support, resource discovery, class initialization and any required metadata. Start with macOS arm64. | Started:<br>• GraalVM CE 25.0.5.1 (Homebrew `graalvm` 25.6.5.1) on macOS arm64.<br>• No reflection or resource metadata was needed.<br>• The vector build needs `--add-modules jdk.incubator.vector -H:+VectorAPISupport`.<br>• Each build records its `native-image --version` output and exact command in `build-info.txt`.<br>• Not yet pinned for release. |
| T8.2 · Native builds | Build scalar and vector variants from the same production sources. Verify the executed path and inspect generated code for the important vector operations. Document any fallback. | Both variants are built from the same sources with `-O3`, and each reports its executed path.<br>• The vector build was first about 3 times slower than scalar. The disassembly showed that Native Image had not inlined three one-line helpers in `VectorPlanes.trade`. Writing them out in place fixed it, with no change on the JVM.<br>• The vector build is now slightly faster than scalar.<br>• `-O3` is clearly faster than `-O2` in this CE build. No build used `-Ob`.<br>• Still to do: reduce allocation of about 0.3 MB per 32 KB encode, and check the other vector kernels. |
| T8.3 · Standalone CLI | Provide a native encode/decode tool with explicit profile and options. Load definitions at runtime. Require no separately installed JVM. Keep model loading and chat rendering with consumers. | Not started |
| T8.4 · Shared library | Define a versioned C ABI with documented lifecycle, UTF-8 and byte handling, result ownership, error reporting, concurrency and cleanup. Exercise it from a small C consumer. | Development version:<br>• `libburrtoken` with C ABI version 1.<br>• It reads tokenizer settings from GGUF headers only.<br>• Examples in C, C++, Python, Go and Rust match the Java library. |
| T8.5 · Qualification | Run the conformance suite and the matched M4 Max comparison below. Report supported configurations and any limitations separately. | Conformance replay passed through the C ABI on both variants. The matched comparison has not been run. |
| T8.6 · Distribution | Plan reproducible platform builds, CI smoke tests, manifests, checksums, clean installation and rollback. Keep the standard JAR available. Larry approves native publication separately. | Not started |

A 17 December working draft numbered these milestones N1–N6, in the same order.

**Qualification proposal.**

The comparison:
- Compare four builds on Larry's M4 Max under protocol v2: HotSpot Java 25, HotSpot with its AOT cache, Native Image scalar and Native Image vector.
- Use the same consumer, tokenizer definition, options and corpus for each, and record each build's JVM or native identity and the route it actually takes.
- Measure process launch, definition loading, first encode and sustained throughput separately.
- Measure steady and peak resident memory, allocations and distribution size.
- Report 4K and 32K, new and repeated text, and the default and retained state, each separately.

Correctness and targets:
- Require exact ordered IDs, decoded bytes, streaming, controls, errors and isolation against the pinned reference. Keep one implementation.
- **Proposed target, awaiting Larry's approval:**
  - at least 98% of matched, warmed HotSpot throughput at each depth for the corresponding route;
  - demonstrable reductions in cold start-up and resident memory.
- Predeclare the workloads, the minimum meaningful reductions and the noise rules before measuring.
- The 17 December working draft records a related decision by Larry: a native build that starts faster but misses the throughput target ships only as a separate, clearly labelled fast-start edition, and it must meet every other criterion.

**Ownership.** BurrToken owns library compatibility and its native deliverables. EI Phase 13 and Barista own their own executable builds and end-to-end measurements. A standalone tokenizer result cannot establish application-wide savings.

**Known so far.** This was a rough development check on 18 December, on a Mac in normal use, encoding one 32 KB English text. It is not a qualification result.
- The native scalar library started in under 1 ms and needed no warm-up.
- It took about 185 µs per encode, and the fixed vector build about 181 µs. A warmed JVM took 71 µs on its scalar path and 61 µs on its vector path. That is below the proposed target.
- Reading the tokenizer from a GGUF file took about 0.3 s in every build.
- GraalVM CE offers no profile-guided optimization.
- Oracle has [separated GraalVM from the Java release train](https://blogs.oracle.com/java/post/detaching-graalvm-from-the-java-ecosystem-train). Keep the Java build complete on its own, and keep the C ABI independent of GraalVM.

References: [GraalVM Native Image](https://www.graalvm.org/jdk25/reference-manual/native-image/), [GraalVM 25 release notes](https://www.graalvm.org/release-notes/JDK_25/) and the [JDK 25 `java` command, including the AOT cache](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html). Verify the behaviour on the exact build selected for T8.

## Synchronising with other roadmaps

The proposed passages for the ExpressoInference, Barista, Cupping and Burr concept roadmaps are unchanged. They are in the [baseline's Sync section](Burr-Roadmap.md#sync-proposed-text-for-the-local-roadmaps). EI has since adopted 5x in its own roadmap, on its local `release/0.4.0` branch.

### Dynamic tokenization for NNJava (proposed)

NNJava coordinates the DT phases in `ljramones/NNJava`, `docs/roadmap.md`, under **Dynamic tokenization**.
BurrToken supplies the shared prompt planner. NNJava owns learned vectors and model weights. GPU execution
belongs to the consumers. Ordinary tokenizer releases, including 1.1.0, proceed independently, as do T5
profile qualification, T7 optimization and T8 native distribution.

- **DT1 and DT2, after NNJava’s DT0 decision.** For DT1, produce deterministic prompt plans with
  half-open base-ID spans, byte spans where defined and protected controls. Start with frequency ranking
  (Bv) and recursive ranking (Dv). Require strict UTF-8 eligibility at every merge, charge the budget per
  rule and preserve ordinary IDs at zero budget. Supply exact tuple expansion, a versioned semantic plan
  identity and reproducible conformance fixtures. In parallel, NNJava’s DT2 can reuse T4 evidence for
  ordinary tokenizer identity, dataset binding and ID parity, or establish that subset on a named
  workload. Full T4 acceptance remains separate. DT1 and DT2 meet at DT3.
- **DT4–DT6, research plans.** Verified plans from a pinned research build suffice for NNJava’s DT4 pilot.
  A favorable pilot leads to DT5, where NNJava needs a pinned producer for fresh project-held-out prompts.
  NNJava binds that planner to the confirmed model, composer and reference cases in its DT6 export.
- **DT7–DT8, runtime planner.** A pinned candidate that reproduces the DT6 plans from raw prompts suffices
  for private EI qualification. Supported distribution requires a published, verified BurrToken planner,
  pinned in both consumers. NNJava rechecks its export and EI qualifies the exact distribution candidate
  before model support is advertised. Each project decides publication or adoption separately.
- **DT9, optional growing sessions.** After DT8 technical evidence, T6 incremental encoding supplies
  stable boundaries. EI Phase 7 decides which corresponding KV state is safe to reuse. NNJava qualifies
  any retraining for the append policy. Single-request work can finish independently.
