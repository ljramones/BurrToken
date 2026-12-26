# Burr phased roadmap

**Release plan · Proposal 0.1 · 16 December 2026**

## Plan. Finish the runtime before EI 5b-1

> The deadline is entry to ExpressoInference (EI) 5b-1. By then a released Burr artifact must be available and EI Phase 5x must have qualified that exact artifact. Burr's own test results cover only the library.

### Critical path

| Stage | Owner | Exit evidence |
| --- | --- | --- |
| T0 | Burr and EI | Frozen baseline, exact profile, independent reference and transfer inventory. |
| T1 | Burr | Standalone Java 25 runtime with exact full encoding, byte decoding and definition identity. |
| T2 | Burr | Decoder for committed IDs, independent parity suite and reproducible qualification report. |
| T3 | Burr | Larry approves release. Publish, retrieve and verify the immutable dependency and test bundle. |
| 5x | EI | Pin Burr, qualify the adapter, preserve all IDs and captures, record the version and obtain Larry's engine sign-off. |
| 5b-1 | EI | Deliver committed streaming, cancellation and replay under the existing serving gates. |

### Work that can run in parallel

Start T0 from the currently qualified engine while EI continues Phase 4. Reserve the four live capture comparisons for 5x. Prepare their runner, prompt sources and access to the approved Mac early. A release-date estimate for Phase 5 does not establish a date for 5b-1.

The new dependency adds to EI's existing prerequisites. Keep the Phase 4 requirement for 5b-1 and the separate 5b-2 chat work. T4 onward covers NNJava, extra profiles, optimization and native builds. Those can proceed independently.

**Status.** This plan supersedes the optional extraction timing in Burr concept section 6. It proposes work and acceptance criteria. The plan itself claims no stage complete. Progress is recorded in the [implementation status](../implementation/STATUS.md).

## T0. Freeze the reference and scope

**Entry** · A specific qualified EI commit, its model revision and the reference materials used by that build are available for inspection. Burr can start with a read-only inventory.

1. **T0.1 Trace the callers.** Locate `LlamaTokenizer.java`, `TokenizerParity.java`, the contents of `src/test/tokenizer/` and both benchmark CSVs. Trace raw text, token counting, special tokens, byte decoding, benchmark bypasses and existing public APIs. Record actual paths and revisions.
2. **T0.2 Record the contract.** Identify supported profiles, GGUF fields, defaults, character data, limits, error behaviour, BOS and EOS rules, literal controls and the current tokenizer digest. Capture the Java environment, native reference revision, command flags and generation procedure.
3. **T0.3 Freeze evidence.** Bind source prompt bytes, options, ordered IDs, decoder examples and original checksums to the same model and source revisions. Locate all four frozen captures. Store only permitted fixtures and hashes in Burr. Keep weights and restricted material in their approved location.
4. **T0.4 Establish a baseline.** Run old EI against the pinned independent cases. Measure CPU-only full encoding at 4K and 32K separately from model load and prefill. Save the procedure and environment for later comparisons.

### Resolve before extraction

| Finding | Required action |
| --- | --- |
| Reference and existing EI disagree | Determine whether input preparation, options or implementation differ. Document and resolve the discrepancy before claiming unchanged behaviour. |
| Only saved IDs remain | Recover the original prompt and options from the approved harness. Decoding the expected IDs into a new prompt cannot establish the original input. |
| Coverage or redistribution is unclear | Identify the owner and keep restricted inputs local. Record a reproducible access procedure for the required comparison. |

**Exit** · A versioned manifest, a file-by-file transfer decision, passing baseline comparisons and a named EI owner for 5x. Flag subsequent EI changes against this manifest before the switch.

## T1. Extract the scalar runtime

**Entry** · T0 has identified the actual behaviour and the scope needed before 5b-1. Start from those semantics, including edge cases.

### Work packages

1. **T1.1 Establish the library.** Create the independent Java 25 build and small public contract. Pin supported inputs, the first release coordinates and dependency policy. Keep production code independent of EI, NNJava, Python, native comparison tools and GPU libraries.
2. **T1.2 Prepare a definition.** Transfer the applicable Llama 3 byte-pair encoding rules and exact character data. Validate ordered tokens, merges, controls, defaults, byte fallback and bounded sizes. Specify a versioned canonical identity and freeze independent digest vectors.
3. **T1.3 Preserve the scalar path.** Extract normalization, splitting, merge selection and byte decoding together with their original ordering rules. Keep the complete scalar operation available as the reference for later work. Defer performance rewrites.
4. **T1.4 Prove independence.** Construct the tokenizer from caller-supplied data in a clean Java process. Exercise multiple concurrent callers, mutated source arrays, empty input, invalid options, unknown IDs and bounded failures.

### Acceptance matrix

| Test | Passing result |
| --- | --- |
| Qualified inputs | Exact counts and every ID equal T0. Byte decoding matches the reference, including IDs that produce partial UTF-8. |
| Effective identity | Equivalent metadata order keeps the digest. Changing an ID, rank, control mapping or effective text rule changes it. |
| Invalid input | A stable error identifies each unsupported profile or inconsistent definition. No partial tokenizer escapes. |
| Standalone use | The candidate runtime dependency graph contains no engine or trainer. Concurrent callers reproduce the single-call result. |

**Exit** · A CPU-only build, reviewed contract and repeatable scalar comparisons. No production EI switch or library publication at this point.

## T2. Qualify streaming and independent parity

**Entry** · T1 passes against the frozen baseline. This stage completes the runtime contract required before 5b-1. It can run without reserving the inference GPU.

### T2.1 Verify committed output

Give each stream independent decoding state. Compare one-shot decoding with every split for short sequences and reproducibly varied chunks for long ones. Exercise incomplete UTF-8, control IDs, normal finish, aborted streams, double finish and writes after closure. Interleave two streams and reuse the same worker for a new request.

An abort must discard pending bytes. A normal finish must match the declared full-decoding policy. Draft selection, cancellation timing, stop matching and confirmed session release stay in EI.

### T2.2 Make Burr the reference-suite owner

Transfer the portable llama.cpp cases, comparison logic, character ranges and regeneration instructions with provenance and applicable notices. Prepare a versioned test bundle with the expected outputs. Keep native reference generation separate from production and ordinary fixture replay. Compare the candidate directly with the pinned independent implementation during qualification.

| Case family | Required comparisons |
| --- | --- |
| Text boundaries | Empty inputs, line endings, trailing spaces, digit runs, contractions, combining characters, non-Latin scripts and supplementary characters. |
| Control behaviour | Automatic insertion on and off, control-looking user text, adjacent controls and explicit recognition modes supported in T0. |
| Fault detection | Deliberately swap IDs, perturb a range or change a control option in a disposable copy. The corresponding checks must fail for the intended reason. |

### T2.3 Seal the report

Bind the candidate commit, Java version, definition identity, reference revision, options, suite hash, case counts and failures. Separate fresh oracle comparisons from replayed fixtures. Keep the first mismatch for diagnosis.

**Exit** · All required cases pass with zero differences. Each negative control failed as expected. T3 receives a candidate and evidence, with no reliance on live engine output as its sole oracle.

## T3. Release Burr first

**Entry** · T2 has passed. The proposed artifact and conformance bundle can be resolved in a clean staging environment and traced back to their source and results.

### T3.1 Prepare the release packet

| Item | Minimum information |
| --- | --- |
| Build | Exact release coordinates, source revision, Java baseline, transitive dependencies, runtime checksum and reproducible build instructions. |
| Semantics | Supported profile, identity schema, options, controls, decoder finalization, known limits and any explicit exclusions. |
| Evidence | Reference manifest, test bundle version and hash, fresh parity report, negative controls and comparison procedure. |
| Handoff | EI adapter mapping, version discovery, receipt field decision, compatibility expectations and owner of any follow-up. |

Build the same candidate twice from clean directories. Require byte-identical release archives and identical SHA256SUMS. Scan the tracked source and unpacked release for home-directory paths and run the release leak scan. Record tool versions and results with the release packet.

Use one immutable version. Do not expose a moving branch, snapshot dependency or local build path as the input to 5x. A release candidate can be checked in isolation before publication.

### T3.2 Obtain Larry's release decision

Present the exact version, artifact hashes, evidence and exclusions for approval. If approval is pending, keep the candidate staged and continue independent preparation. If a release input changes, repeat the affected evidence and present the new identity.

### T3.3 Verify actual availability

After approval, publish the reviewed bytes through the selected distribution channel. Resolve the release and test bundle using a clean cache outside the source checkout. Check hashes and run a standalone example and the pinned conformance cases. Record the source, resolved dependency graph and results.

**Exit** · A published, independently retrievable Burr release with matching digests and an explicit approval record. Pass this version to EI. A missing artifact or changed checksum blocks adoption.

Burr can finish this stage independently of EI. Any later fix needs a new approved version. Preserve the original artifacts and evidence.

## 5x. Adopt the released tokenizer in EI

**Entry** · T3 has released and verified Burr. EI has identified the engine commit that will consume it. This phase is an EI milestone placed before 5b-1. Existing engine dependencies still apply.

### 5x.1 Reconcile and pin

Compare the target engine with T0. If EI has changed tokenization, metadata interpretation or fixtures, qualify the delta first. Pin the exact published Burr Maven bundle by SHA-256 in EI’s `.github/scripts/install-bundles.sh` and pin the conformance bundle. Exercise the consumer install from an empty Maven repository. Record each archive and checksum, including the EI bundle when qualifying the complete six-bundle installation. Check the packaged dependency as well as the development classpath.

### 5x.2 Replace the implementation once

| Location in EI | Required change |
| --- | --- |
| `LlamaTokenizer.java` | Retain a compatible facade if callers need it. Build Burr input from validated GGUF data and delegate. Use the pre-switch build for comparison. Keep one production algorithm in the candidate. |
| `TokenizerParity.java` | Keep an engine integration check. Replay Burr's pinned reference cases through the actual adapter and compare with the T0 engine. |
| `src/test/tokenizer/` | Keep engine-only tests and the bundle reference. Confirm ownership has transferred before retiring duplicate reference assets. |
| `bench/fixtures/` | Preserve `tokens-4k.csv` and `tokens-32k.csv` unchanged. Exercise both the source-text path and the existing benchmark path. |

### 5x.3 Establish receipt evidence

Keep the EI record component `tokenizerDigest` and its existing text key `tokenizer.sha256`. The agreed additional record components are `tokenizerDefinitionSchema`, `tokenizerDefinitionDigest` and `tokenizerLibraryVersion`. Compare each field against its own expected value. See the [EI handoff and Gate A recipe](EI-5x-handoff.md). Record the actual Burr version beside DynamisMLKernels and DynamisGPU. Where necessary, add a distinct schema-qualified definition digest. Bind the loaded artifact to the build manifest and prove that a mismatched pin is detected.

If the complete receipt ships in 5b-1, 5x must supply and test the identity fields through a focused fixture. The full stream receipt and replay remain 5b-1 responsibilities. This avoids a dependency cycle.

**Exit to qualification** · One EI candidate delegates every affected path to the released runtime. Run the checks on the next page before closing 5x.

## Gate. Close 5x before starting 5b-1

Keep one immutable candidate throughout the decision. Run CPU comparisons first. Schedule T0.4 timing and Gate C with Larry’s go and an idle CI GPU lane on the approved M4 Max. Use measurement protocol v2 for timing and hold the shared GPU lock throughout each live capture. Record a blocked hardware check as open.

| Check | Required result |
| --- | --- |
| A. Text through EI | Original 4K and 32K prompt bytes and options produce identical counts and IDs at the prefill boundary. Both CSVs retain their original hashes. |
| B. Independent oracle | The pinned llama.cpp suite passes through the EI adapter. No required case is omitted. Exact ID agreement holds against both the old engine and the reference. |
| C. Numerical contract | Live 4K default, 4K fast exact, 32K default and 32K fast exact each match their original frozen logit bytes. Record four individual results. |
| D. Release identity | Packaged EI loads the approved Burr release. Version and digest evidence agree with the pin. A wrong version and an incompatible definition fail their respective checks. |
| E. Evidence quality | A deliberately wrong ID is caught before execution even when a saved-ID run passes. Record CPU timings and any observed regressions separately from correctness. |

### 5x.4 Make the engine decision

Bind the engine commit, model digest, Burr coordinates and hash, definition identity, suite revision, prompt and capture checksums, run conditions and results. Present the evidence to Larry for EI adoption and release approval. Reference the exact approved candidate in the engine record. Publish the consuming EI release only after the Burr release and the applicable engine approval.

If a change is needed, identify the affected layer, fix it there and rerun the dependent checks on the final candidate. Restore the previous qualified EI build if needed. Never silently switch tokenizers inside a request or replace an expected capture.

**Exit** · Checks A through E pass and Larry accepts 5x. With EI's other prerequisites met, 5b-1 can begin. It still owns live commitment, cancellation, stop handling, complete receipts and replay. Chat rendering stays in 5b-2.

## T4–T5. Training and additional profiles

These milestones can proceed independently after T3. Sequence them by the first real consumer need. They do not change the 5x gate for the qualified Llama path.

### T4 · Qualify one NNJava workload

**T4.1 Select the workload.** Choose a real training or fine-tuning dataset, a frozen definition and explicit formatting, control, masking and packing conventions. Keep a reviewed reference independent of the new encoder.

**T4.2 Integrate and compare.** Make NNJava consume the released runtime directly. If a batch API is needed, require that every record matches a standalone call in input order. Compare packed sequences, example boundaries, positions, labels and loss masks. Reject mismatched pre-tokenized data.

**T4.3 Verify the handoff.** Save and reload the checkpoint with the tokenizer identity. Compare a common prepared conversation up to the generation point with independent expected IDs. Verify the exported token-to-row mapping through NNJavaBridge when conversion is required.

**Exit** · A reproducible training example and checkpoint retain their inputs and identity. NNJava runs without EI. The engine still runs without NNJava.

### T5 · Add only the profiles consumers require

| Trigger | Required work |
| --- | --- |
| EI Phase 5 or 6 needs another variant | Inventory its metadata and semantics early. Qualify a distinct profile against its own oracle. Release Burr before the first EI release depending on it. |
| NNJava needs a different algorithm | Require a real dataset, explicit rules, reference outputs and consumer evidence. Evaluate WordPiece or Unigram independently of the first BPE profile. |
| A project needs to learn a vocabulary | Scope an optional trainer separately. Record corpus provenance, training settings and reproducibility, then reload the emitted definition using the runtime alone. |

### T5 notes · Other vocabularies and tokenizer files

**Added 17 December 2026.**

**What Burr accepts today.** One profile, Llama 3.1: 128,256 entries, its control tokens and its text-splitting rules. Anything else is refused with a clear error. Llama 3.2 1B Instruct carries exactly the same tokenizer data: its identity is the qualified `18dce9a1…`, and every ID matched llama.cpp on 4,424 texts (17 December). So Burr 0.1.0 already serves it, as it does the Llama 3.1 8B file EI uses. Llama 3.3 has not been tested.

**What the projects need, in order**

| Order | Vocabulary | Needed by | Work in Burr |
| --- | --- | --- | --- |
| 1 | SmolLM2, then GPT-2 | EI Phase 5, planned for about 23 December, whose qualification set includes SmolLM2-135M. Also NNJava T4 | Same kind of tokenizer. Smaller vocabularies and different splitting rules. NNJava's current tokenizer can serve as a second comparison. |
| 2 | Qwen3 | EI Phase 6, planned for about 26 December, then 10 and 12 | Same kind of tokenizer. New splitting rules, control tokens and reference cases. Over 150,000 IDs, so the fast encoder's limit must rise. |
| 3 | Gemma 3, Mistral, Llama 2 | EI Phase 6, then Mixtral in Phase 10 | **A different kind, SentencePiece.** It marks spaces with a symbol, merges by score without splitting the text first, and falls back to single bytes. It needs its own encoder and cannot reuse the fast path. |
| 4 | gpt-oss | EI Phase 11 | Same kind as Qwen3. About 200,000 IDs. |

**Limits found in the fast encoder**

- It packs IDs into 17 bits, so it takes at most 131,070 entries. A larger vocabulary falls back to the slow reference path. It stays correct but loses the speed. On paper the layout has one spare bit, which would allow about 262,000 IDs. This needs a trial and a full ID check.
- It needs merge rules whose order follows their IDs. Llama 3.1, SmolLM2, GPT-2, Qwen2 and Qwen3.5 all meet this, checked on 17 December. Gemma 4 does not. Check the actual Qwen3 file too.
- It needs a token for every single byte, and so does the reference path. **SmolLM2 has none for 21 of the 256 bytes.** Valid text can contain eight of them: six control characters and the first byte of some rare, mostly unassigned characters. llama.cpp drops such bytes without a word.
- It accepts only normal and control tokens. Qwen2 and Qwen3.5 also mark 290 entries as user-defined, and Burr refuses those today.
- Its character classes and window rules follow Llama 3.1's splitting pattern. Qwen3 splits numbers one digit at a time. Each profile needs its own rules on both the vector and scalar paths.
- Some tokenizer files ask for Unicode normalisation that other copies of the same model leave out. Settle this against the chosen reference before freezing a profile.

**Tokenizer files.** The library takes prepared arrays and reads no files. EI reads GGUF itself, and NNJava reads `tokenizer.json`, `vocab.json` and `merges.txt`. Command-line users and other languages have neither, so T8 needs a reader.

1. Keep the core library free of file formats and dependencies. Put readers in a separate, optional module.
2. Start with `tokenizer.json`, then GGUF metadata. Java 25 has no JSON parser of its own, so write a small strict one or agree on a dependency.
3. Treat every file as untrusted. Bound all sizes. Refuse any setting Burr does not support, by name, and never ignore it.
4. The same model read from either format must give the same definition identity and the same IDs.
5. Consider a saved, ready-to-load table file, keyed by definition identity and checksum. Building the tables takes over 200 ms today.
6. Ship no Llama vocabulary. Users supply their own file. Check each licence before using any other vocabulary as a public test case.

**Versions in EI** · Plan agreed with Larry, 17 December 2026.

| EI work | Burr version |
| --- | --- |
| 0.4.0, Phase 4 and 5b-1 | 0.1.0. Phase 4 does not depend on the tokenizer, so nothing changes under it |
| Phase 5 opens | 0.3.0 if it is released by then, otherwise 0.2.0. Going straight to 0.3.0 saves one version change and one round of checks. Phase 5 must reproduce the 8B captures anyway, so run the four live comparisons once for both |
| Phase 5 closes | 0.3.0 at the latest. 0.2.0 supports only Llama 3.1, which is not enough for Phase 5's exit |
| Phase 6 | 0.4.0 for Qwen3, 0.5.0 for Gemma 3 and Mistral |

**Family survey** · 17 December 2026. Evidence in `.benchmark-evidence/trial-20261217-library/families`.

- **One general design covers every family tested.** A prototype that copies llama.cpp's own table of splitting rules, its character data and its merge loops matched llama.cpp exactly on 16 vocabularies: GPT-2, Llama 3, Qwen2, Qwen3.5, SmolLM2, StarCoder, Falcon, DeepSeek LLM and Coder, Command-R, MPT, Refact, Llama 2 and Mistral, Phi-3, Baichuan and Gemma 4. Each ran with special tokens on and off, on 4,424 texts: development documents, conformance cases and generated edge cases. About 60 million IDs, no difference.
- **So adding a family is mostly data.** The rules come from the pinned llama.cpp. Speed is separate: the prototype is about four times slower than llama.cpp, and Burr's fast encoder is about 45 times faster than the prototype. Every family can be correct first, then fast where a consumer needs it.
- **Three kinds of tokenizer.** Byte-level BPE (most families), SentencePiece (Gemma 3, Mistral, Mixtral, Llama 2, Phi-3) and BPE on raw text with marked spaces (Gemma 4). WordPiece and Unigram appear only in embedding models, which no plan needs.
- **Copy llama.cpp, not the model's own tokenizer.** llama.cpp uses its own Unicode tables and groups some letter classes together. Its SentencePiece path skips the model's Unicode normalisation. Burr must copy these choices to give EI's IDs, as it already does for Llama 3.
- **Special tokens follow llama.cpp's rules.** User-defined tokens are always split out, even with special tokens off. Tokens with certain names become control tokens whatever the file says, such as `</s>` in Qwen and the fill-in-the-middle markers in DeepSeek Coder, with exceptions such as Gemma 4's `</s>`. llama.cpp also changes four gpt-oss tokens and trims spaces after Phi-3's special tokens. Some name groups depend on an unordered lookup when a vocabulary has two spellings. Watch for that.
- **Whole-word lookup.** llama.cpp looks for the whole word first only for Llama 3, Mistral Nemo (Tekken) and a few others, not for Qwen3, Qwen3.5 or gpt-oss. For GPT-2, SmolLM2 and Qwen2 the shortcut gives the same IDs anyway, because merging always reaches the whole token. Llama 3 has 588 tokens where it does not. Check each new vocabulary before using the shortcut.
- **Missing bytes are common.** SmolLM2 lacks 21 byte tokens, Falcon 15, StarCoder and Refact one each. llama.cpp drops such bytes.
- **NNJava agrees with llama.cpp.** Its SmolLM2 tokenizer gave the same IDs on every text it accepted. It refused only the texts with missing bytes. Moving NNJava to Burr changes none of its training IDs if Burr refuses those texts by default.

**Release plan for more models** · Proposed 17 December 2026. Each release needs Larry's approval.

| Release | Contents | Ready for |
| --- | --- | --- |
| Burr 0.1.0 | The qualified Llama 3.1 release, unchanged | EI 0.4.0 |
| BurrToken 0.2.0 | The fast encoder, Llama 3.1 only | Other users, and EI's fallback for Phase 5 |
| BurrToken 0.3.0 | Profiles, SmolLM2, GPT-2, and a check of Llama 3.2 1B and 3B | EI Phase 5, NNJava T4 |
| BurrToken 0.4.0 | Qwen3, with room for larger vocabularies | EI Phase 6 |
| BurrToken 0.5.0 | SentencePiece, for Gemma 3 and Mistral | EI Phase 6, then 10 |

**0.3.0, in order**

1. Make the profile a value: vocabulary size, splitting rules, control tokens, start and end tokens. Llama 3.1 becomes the first profile and keeps its identity and every ID. Add the general reference path from the family survey, so that every byte-level family is correct before any of it is fast.
2. Accept the end token that each Llama 3.2 file declares. Burr insists on `<|eot_id|>` today, and a base model can declare `<|end_of_text|>`.
3. Add the SmolLM2 splitting rules to the reference path, then scalar, then vector. Digits stand alone, contractions are lower case only, and line breaks have no rule of their own. GPT-2 differs from SmolLM2 only in keeping digits together.
4. Handle missing byte tokens. llama.cpp drops them, and NNJava's tokenizer refuses the text. Proposed rule: refuse by default with a clear error, so training data never loses text unnoticed. EI can ask for llama.cpp's behaviour, and then the IDs must match it exactly.
5. Build a SmolLM2 reference from the pinned llama.cpp, with NNJava's tokenizer as a second comparison. Use the GPT-2 vocabulary and test cases that come with llama.cpp.
6. Show that Llama 3.1 has not slowed down with a short paired screen. No benchmark night is needed unless it has.

**0.3.0 is done when** every ID matches llama.cpp on both paths for each profile, planted faults are caught, all Llama 3.1 checks still pass, and a wrong or unknown profile is refused by name.

**Progress, 17 December** · Steps 1 to 5 are done on the local branch `feature/profiles` (not pushed; last commit 9673c27). It also brings Qwen3 (`qwen2`) and gpt-oss (`gpt-4o`) forward from 0.4.0, on the reference path. GPT-2, SmolLM2, Qwen3, gpt-oss, Llama 3.2 and Llama 3.1 all match llama.cpp exactly on 4,424 texts: IDs, decoding, streamed decoding and every token's class, on the scalar and the Vector API kernels. GPT-2 and SmolLM2 have the fast encoder, with a 64-byte window piece finder; indicative speed for SmolLM2 is 190 MB/s against 7 MB/s for its reference. All nine planted faults are caught. The README explains tokenization for non-experts and lists the supported families. Still to do: the paired screen of step 6, after tonight's run.

**Model files** · Llama 3.2 1B, Qwen3 0.6B, Gemma 3 1B and gpt-oss 20B are in `AI-extra/tokenizer-models`, outside the repository, with their checksums verified. The family prototype matches llama.cpp with no differences on Qwen3, Gemma 3 and gpt-oss as well, so 0.4.0 and 0.5.0 start from a proven reference.

**0.4.0 adds** 18-bit IDs on the fast path, the Qwen2 splitting rules and user-defined tokens. Check the larger layout on Llama 3.1 first, because it changes the code that the benchmark measured.

**0.5.0 adds** a separate encoder for SentencePiece. Build the correct reference version first and make it fast later.

**Identity.** Each profile gets its own schema name beside `burr.llama31-bpe.v1`, which never changes meaning. EI currently pins one exact Burr version, so each new profile means a new release and a new pin there.

**Exit per profile** · New cases pass and the complete existing reference suite stays green. Each affected consumer qualifies its own adapter and outcomes. Keep unsupported variants explicit.

## T6–T7. Optimize where it pays

### T6 · Incremental encoding for EI Phase 7

**Entry** · Full encoding is qualified. EI can supply equivalent multi-turn inputs and cache states. Burr can validate its text-only work before the EI cache is available.

1. Preserve a full-encoding reference. Track the previous prepared input, definition, controls and options within one permitted scope. Restart only at a proven stable boundary. Fall back to full encoding when proof is unavailable.
2. Exercise edits, appends, truncation, template changes, digit runs, Unicode, whitespace, special-token boundaries and incompatible state. Require full ID equality at every turn, including fallback.
3. EI separately compares IDs to the actual cached prefix and applies its cache constraints. Compare paired runs at 4K and 32K with the same initial state. Report hits and misses, fallback frequency, reused IDs, prefill and end-to-end latency.

**Exit** · Identical inputs reach the model, the existing numerical contract holds, and measured savings from tokenization are separated from prefill savings. Recheck isolation across users and sessions.

### T7 · Measured speed work for EI Phase 7b

| Order | Candidate and decision |
| --- | --- |
| T7.1 | Measure residual tokenization cost after T6. If immaterial, record the result and defer further changes. Evaluate training throughput separately. |
| T7.2 | Test primitive buffers, hash tables and reusable merge workspaces. Measure bytes allocated per operation, retained capacity and peak memory. |
| T7.3 | Test bounded exact piece memoization with explicit ownership and eviction. Cover cold, repeated and varied text. Prohibit cross-user reuse. |
| T7.4 | Test an optional Vector API ASCII path against the scalar reference. Force both accelerated and fallback paths, including mixed-script boundaries. |

**Exit per change** · Predeclare the relevant workload and success criterion. Retain only demonstrated improvements with exact parity and bounded memory. Release each adopted Burr change before updating its consumer.

## T8. Native builds and distribution

**Added 17 December 2026 · Proposal.** Compile Burr ahead of time with GraalVM Native Image. Burr uses no GPU and has a full conformance suite, so it can settle the method before EI Phase 13, Cupping S7 and Barista B8. T8 is not part of the EI 5x gate, and the Java library remains the reference.

**Entry** · T3 has released Burr with its algorithms frozen. N3 and N4 also need the tokenizer file reader described in the T5 notes.

### Milestones

| Milestone | Deliverable |
| --- | --- |
| N1 Compatibility | A pinned GraalVM version, edition and licence. The conformance suite runs in a native build. Record which vector operations compile to machine instructions. |
| N2 Scalar and vector builds | Both paths built from the one source tree, with and without profile guidance where the edition offers it. The faster path for each platform is chosen by measurement. |
| N3 Command-line tokenizer | A standalone program that reads a tokenizer file, encodes and decodes. No Java installation. No Llama vocabulary in the download. |
| N4 Shared library | A C interface with opaque handles, error codes and buffers the caller owns. Document threads, shutdown and which calls remember text. Examples from Python and one other language. |
| N5 Qualification | The matrix and criteria below, on every platform offered. |
| N6 Packaging and CI | Repeatable builds with checksums, licences and the conformance suite in CI. Each platform builds on its own machine. |

### Matrix

| Configuration | Purpose |
| --- | --- |
| Java 25, vector and scalar | Production reference |
| Java 25 with its AOT cache, vector and scalar | Lower start-up cost without a new toolchain |
| Java 25 trimmed with `jlink` and bundled | The other way to need no Java installation |
| Native Image, scalar | Native baseline |
| Native Image, vector | Native candidate |

Measure download and installed size, time from launch to the first IDs, peak and settled memory, sustained speed on new and repeated text, the 95th percentile, and build time. Report cold and warm figures separately.

### Acceptance

- Every token ID is identical across the conformance suite.
- Sustained speed is at least 98% of Java 25 on the same path. A slower build can ship only as the separate edition below.
- Start-up time and resident memory are measurably lower than every Java configuration above.
- No separate Java installation is needed.
- One Java source tree, with no second copy of an algorithm.
- The same privacy and cache ownership guarantees. The default call keeps nothing.

A measured lack of benefit is a valid reason to defer, as in Cupping S7.

**Fast-start edition** · Decided by Larry, 17 December 2026. A native build that starts faster but misses 98% ships as a separate, clearly labelled edition. It must meet every other criterion. Its name, download and documentation say that it starts faster and runs slower, with both measured figures. The Java library stays the default and the reference.

### What is already known

Single-process trials on the M4 Max, 17 December, medians of four or eight launches. They include reading the definition file.

| Java 25 configuration | Launch to exit | Preparing the tokenizer | First 4K text | Peak memory |
| --- | ---: | ---: | ---: | ---: |
| Vector | 0.39 s | 223 ms | 62 ms | 366 MB |
| Vector with AOT cache | 0.39 s | 232 ms | 59 ms | 358 MB |
| Scalar | 0.32 s | 229 ms | 2.9 ms | 343 MB |
| Scalar with AOT cache | 0.27 s | 201 ms | 2.7 ms | 365 MB |

The Burr jar is 67 KB and the full JDK here is 294 MB. A `jlink` runtime with only what Burr needs is 33 MB. With it the scalar build took about 0.4 seconds.

1. **Preparation dominates start-up, not Java.** Java itself starts in 20 to 30 ms. Building the tables takes over 200 ms, and 86 MB of heap stays in use afterwards. Try a prepared table file first, since it would help every configuration. A native build must not contain the Llama vocabulary to avoid this step.
2. **The vector path is slow on its first text.** Java has not compiled it yet. Short-lived programs should use the scalar path.
3. **The vector path is the main native risk.** The [GraalVM 25 notes](https://www.graalvm.org/release-notes/JDK_25/) call Vector API support experimental and list load, store, basic arithmetic, reduce, compare and blend. Burr's character classes also need table lookups, shuffles and reinterpretation. Its merge step needs only loads, minimum and reduce. N1 should time the two separately. Today the library takes the vector path whenever the module is present, so a native build needs an explicit choice.
4. **Memory management will differ.** Native Image offers the G1 collector on Linux only. On a Mac it uses the Serial collector, and the default call allocates 100 to 200 KB for a 4K text.
5. **Platforms.** The same notes say support for Intel Macs ended with 25.0.1, although Oracle's support page still lists them. Plan for Apple silicon and Linux first.
6. **The toolchain may change.** Oracle has [separated GraalVM from the Java release train](https://blogs.oracle.com/java/post/detaching-graalvm-from-the-java-ecosystem-train). Keep the Java build complete on its own.

Burr supports only the Llama 3.1 vocabulary. Before offering N4 to other languages as a general tokenizer, add the T5 profiles those users need.

### What each project takes from this

| Project | Native responsibility |
| --- | --- |
| Burr | Compatibility method, native distribution and measurements |
| Cupping S7 | Standalone model scanner |
| ExpressoInference 13 | Native engine. It compiles Burr in from Java source or the jar, so the C library is not needed there |
| Barista B8 | Single-file local server |
| NNJava | Evaluated separately, for training work |

A native Burr does not remove Java from an EI or Barista that still runs on Java.

**Exit** · For each platform, a decision to ship as the main native build, ship as the fast-start edition, or defer. Include measurements, checksums and the full comparison log.

## Sync. Proposed text for the local roadmaps

Copy the relevant passage into each project's planning queue. Preserve the existing milestone numbers. These passages describe proposed dependencies and do not authorize publishing a release.

### ExpressoInference · docs queue item 12

**Phase 5x · Adopt Burr before 5b-1.** After Burr T3 publishes a verified Java 25 release, pin that artifact and qualify the EI adapter. Add 5x to the existing prerequisites for 5b-1. Retain Phase 4 and the separate 5b-2 renderer. Keep EI responsible for GGUF validation, prompt preparation, chat rendering, execution and KV reuse.

Burr owns the reusable llama.cpp suite and character data. EI keeps adapter parity, original prompt fixtures and all four frozen captures. Require identical prompt IDs through the text path, the independent reference match and four byte-identical live results. No re-freeze. Obtain Larry's approval at each release layer, Burr first.

Preserve the tokenizer digest. Record the resolved Burr version beside DynamisMLKernels and DynamisGPU in 5b-1. Test identity production in 5x. Full streaming and replay remain in 5b-1. Assign incremental encoding, allocation reduction, memoization and the ASCII fast path to Burr. EI measures integration in Phases 7 and 7b.

### Barista · B3, B9 and B4

EI remains Barista's authority for tokenization, rendering and execution. It uses its pinned Burr release. Use EI's counts and IDs. Bind the reported tokenizer identity and Burr version to the applicable compatibility and receipt checks. Revalidate changed dependencies. Preserve the separate streaming and chat gates. Add no direct tokenizer dependency.

### Cupping · S5.3, S5.4 and S6

Keep static inspection independent of Burr. Barista passes the eligible GGUF revision to EI for its own validation, including construction of the tokenizer through Burr. Link EI's tokenizer identity and Burr version to integration evidence. Keep scanner coverage, admission and engine compatibility decisions separate.

### Burr · concept section 6

The first required consumer is EI. Complete T0 through T3, then qualify EI 5x before 5b-1. NNJava adoption and later optimization follow independently. Retain the original exactness and independence requirements.
