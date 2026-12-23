# BurrToken 2.0.0 design

**23 December 2026 · [2.0.0 user guide](../User-Guide.md).** Version 2.0.0 follows the public 1.0.0 release and the locally staged 1.1.0 build. The supported alignment contract refuses non-reversible mappings. The performance comparison is a separate follow-up under the [paired evaluation plan](../../bench/evaluation/2.0.0.md). Earlier readiness notes describe their dated snapshots.

**23 December 2026 · local development snapshot.** Based on 1.1.0 at `6822602`, including the UTF-8 encoder.

## Release readiness review

**23 December 2026 · reviewed runtime `aaf7d3a`.** Keep 2.0.0 in development. The core and optional APIs are ready for qualification within the scope below. Freeze that scope before adding features. The [release gates](#original-release-gates) still require evidence on the final artifacts.

| Goal | Implementation and regression evidence | Qualification boundary |
| --- | --- | --- |
| Core tokenizer and UTF-8 | Tokenizer and TokenEncoder retain String and strict byte slices. DirectGptTest, PackedQwenTest and PackedOssTest cover the newer packed paths. | Six tested GGUF fixtures accept direct bytes. Other paths may decode first. The no-regression performance gate is open. |
| BT-001 · Resolution | ModelCatalog, TokenizerFiles and GgufTokenizer distinguish pins, rules and metadata. Profile and loader tests cover refusal and identity. | Use the [coverage table](#tokenizer-coverage-audit) per revision. Keep experimental families opt-in. A catalog pin alone cannot verify a vendor template or model weights. |
| BT-002 · Accounting | Prompt and CountTest cover literal text, UTF-8, explicit IDs, overhead, reserve and marginal costs. | Only caller-rendered input is counted. No provider usage claim. |
| BT-003 · Incremental counting | TokenSession and PlanningTest cover edits, partial input, rollback and fresh-encode comparisons. | Stable prefix reuse is profile-specific. Other inputs can require full recounts. |
| BT-004 · Alignment | TokenAlignment exposes byte, UTF-16 and scalar ranges, partial scalars and inserted BOS. TokenAttributionTest checks evidence attribution. | Non-reversible transformations fail closed. The original goal of marking non-invertible spans remains narrower in code. Document refusal as the supported contract or add explicit unavailable spans before promising that capability. |
| BT-005 · Selection | EvidencePlanner, PlannerComparisonTest and PlannerDiagnosticsTest cover dependencies, reserves, four strategies and exact final counts. | EXACT allows 16 optional groups. The [bounded counterexample](#bounded-evidence-selection) shows the heuristic can miss utility. |
| BT-006 through BT-009 | Count-only APIs, experimental BPE, session buffer reuse and exact-search pruning have implementation and regression coverage. | The [follow-up](#bt-006-through-bt-009--implementation-follow-up) groups these items. Allocation and speed claims await measurement. |
| Additional workflows | ModelComparison, ContextAssembler, ContextSession, TokenChunker, TokenBatch and DocumentStream have dedicated tests. | Qualify retention, source fidelity, resource use and end-to-end cost separately from core tokenization. |

### Evidence checked at this revision

- The clean build reports total 160 tests with zero failures, errors or skips. The packaged planning replay passed for Llama 3.2, Qwen3 and GPT-OSS. The [native comparison totals](#native-reference-results) are cumulative development evidence from earlier runs.
- All three staged 1.1.0 assets matched the [recorded checksums](../../qualification/releases/1.1.0/SHA256SUMS). Comparing `javap -protected -s` output found all 10 public types and 64 public or protected member declarations and descriptors retained. The snapshot JAR's `jdeps` output lists java.base and jdk.incubator.vector. Scalar execution passed without enabling the vector module.
- ScalarParity, BurrSubject and ConsumerSmoke compiled against both runtimes using the 1.1.0 conformance JAR. BurrSubject compiled against 1.1.0 ran with the snapshot and a saved pinned definition. Per mode, scalar and vector each passed 2,660 encodes, 5,320 decodes and 128,256 pieces per rendering mode. Each of Tokenizer, TokenEncoder and shared WordTable passed 2,660 pinned UTF-8 encodes, 3,094 String comparisons, 2,447 refusals and five range checks. This sampled compatibility check leaves final Maven consumer qualification open.

### Remaining work in release order

1. Freeze the advertised default revisions, options and alignment contract. Obtain a separate trusted Llama 3.1 file for the outstanding native check. Keep lossy SmolLM2 and Falcon comparisons distinct from strict input. Retain the documented gaps for real Phi-3, Command-R, T5 and arbitrary JSON configurations.
2. Prepare a paired 1.1.0 and candidate workload manifest under the [evaluation protocol](../../bench/evaluation/FORMAT.md). Freeze cases, input identities, modes, noise thresholds and decision rules before measuring. No committed 2.0.0 comparison plan was identified in the evaluation directories. Timing remains deferred and unscheduled.
3. When ready for an approved candidate, replace the snapshot version on a dedicated revision. [Staging](../../scripts/stage-release.py) requires a numeric release version and two reproducible builds. Verify the runtime, conformance JAR and Maven archive. Run [release qualification](../../qualification/release.py) and repeat per-profile native, String, UTF-8, consumer and compatibility checks against the staged bytes.
4. When separately authorized, measure those exact artifacts on idle hardware under the frozen plan. Include the workloads and metrics in the release gates below. Evaluate optional workflows separately. Investigate repeatable regressions and requalify any changed artifact.
5. Record the final checksums, source revision, results, coverage exceptions and rollback instructions under `qualification/releases/2.0.0/`. Publish only after release approval. Consumer adoption and repinning, native distribution, NNJava training and engine-specific integration have separate roadmaps.

## Tokenizer coverage audit

A profile describes encoding rules. A catalog pin identifies a particular tokenizer definition. Neither establishes model weights, chat rendering or performance. For a prepared tokenizer, inspect `tokenizer.encoderPath()` for ordinary merges and `tokenizer.utf8Path(options)` for input handling. The latter reports `DIRECT` or `DECODE_TO_STRING` for both counting and encoding, including reusable encoders. Both enforce strict UTF-8. A packed merge path can still decode the input first.

| Vocabulary or rules | Loading and evidence | UTF-8 input |
| --- | --- | --- |
| Llama 3.2 1B Q4_K_M | Default, pinned, fresh scalar and vector checks. Llama 3.1 8B Q4_K_M has the same tokenizer pin and historical native evidence. | Direct on the tested packed path |
| GPT-2, SmolLM2 | Default. Both passed fresh scalar and vector checks. SmolLM2 uses a converted vocabulary fixture. | Direct on the tested packed paths |
| Qwen2 fixture, Qwen3 0.6B Q8_0 | Default, fresh scalar and vector checks. Qwen3 has a reference catalog pin. | Direct on the tested packed paths |
| gpt-oss 20B MXFP4 | Default, pinned, fresh scalar and vector checks. | Direct on the tested packed paths |
| DeepSeek LLM, DeepSeek Coder, Qwen35, MPT, Refact, StarCoder | Experimental GGUF vocabulary fixtures, fresh native checks | Decode first |
| Falcon | Experimental GGUF fixture. Native comparison requires explicit missing-byte skipping. | Decode first |
| Earlier llama-bpe fixture | Experimental general encoder. The fixture lacks a required Llama 3.1 control. | Decode first |
| Gemma 3 and 4, LLaVA, Mistral Nemo and Small 3.2 | Experimental GGUF catalog pins, fresh native checks | Decode first |
| mxbai-embed-large and nomic-embed-text | Experimental GGUF WordPiece. Two files share one definition. Fresh native checks. | Decode first |
| T5-style Unigram | Experimental, invented 23-piece fixture with independent pin only | Decode first |
| Phi-3 and Command-R | Explicit definitions with invented tests. No real revision qualified. The Command-R GGUF includes normal pieces outside the byte alphabet and remains refused. | Decode first for accepted definitions |
| Hugging Face JSON | See the [configuration table](#automatic-file-and-directory-loading). Twelve development fixtures passed 7,500 inputs. Vendor files and converted tables are distinct evidence. | Packed Llama and GPT-2 may use direct input. Inspect the actual path for the supplied options. |

Use `ModelCatalog.experimentalSurveyModels()` with names such as `ggml-vocab-qwen35` and revision `b12977`. The eight entries are tokenizer fixtures. The default GGUF loader remains unchanged. Unrecognized profiles, arbitrary normalizers, standalone SentencePiece model files and missing metadata have no automatic fallback. An unpinned definition can support a rule without verifying a model revision.

### Packed GPT-OSS GGUF

Eligible GGUF vocabularies with the `gpt-4o` pre-tokenizer now use the packed scalar or vector encoder for String and direct UTF-8 input. The tested gpt-oss-20b MXFP4 tokenizer contains 201,088 entries and 446,189 merge rules. Its definition pin is unchanged. This result applies to the pinned local tokenizer and raw input options. It does not establish hosted model counts or chat framing.

The splitter follows llama.cpp b12977's collapsed Unicode classes. ASCII case transitions, non-ASCII letters and marks, optional contractions, groups of up to three numbers, and slash or line-break suffixes affect piece boundaries. The vector path checks 16 ASCII bytes at a time within case runs. Unsupported vocabulary layouts retain the reference path.

The [boundary tests](../../src/test/java/org/dynamisengine/burrtoken/PackedOssTest.java) compare the packed splitter with the reference regex directly, including 4,000 generated texts. The packaged [coverage replay](../../qualification/profiles/CoverageReplay.java) passed 16,000 GPT-OSS ID sequences, 32,000 decodes and 3,092 UTF-8 slice checks across scalar and vector modes. Both modes reached 68,783 distinct upper-range IDs. Each checked 69,884 complete upper-range spellings alone and inside a word. Another 132 entries contain partial UTF-8 sequences and were checked as raw pieces. All 279,536 complete-spelling comparisons matched the Java reference. No timing was collected.

### Packed Qwen2 and Qwen3 GGUF

The default GGUF loader now selects packed scalar or vector execution and direct UTF-8 for eligible `qwen2` definitions. The Qwen2 vocabulary fixture and Qwen3 0.6B Q8_0 each have 151,936 entries. The packed merge table uses two 18-bit operands and a 25-bit order. A control such as `</s>` can be a merge target without becoming an ordinary whole-piece lookup. The splitting rules use a single Unicode number per piece and the pinned llama.cpp character classes.

The tokenizer pin is unchanged. The packed encoder still requires reachable ordinary tokens, compatible merge order and a table that fits. Other layouts use the reference encoder. Qwen35 and the Hugging Face JSON variant have different splitting or normalization rules and stay on their existing paths. Do not infer a particular path from the model name. Check `encoderPath()` and `utf8Path(options)`.

The [coverage replay](../../qualification/profiles/CoverageReplay.java) compared both packed modes against llama.cpp b12977 on 4,000 generated texts per vocabulary with control parsing off and on. Across the four Qwen runs, 32,000 ID sequences, 64,000 decodes and 6,184 UTF-8 slice checks passed. GPT-2, SmolLM2 and Llama 3.2 also passed in both modes with the widened layout.

A separate Java reference check visited all 20,864 vocabulary entries at or above ID 131,072 per Qwen fixture. Each contained 20,769 complete UTF-8 spellings, tested alone and inside a larger word. The other 95 spellings per vocabulary could not form standalone UTF-8 inputs. All 166,152 comparisons across both modes and vocabularies matched. Re-encoding can split a spelling, so the check observed 19,677 distinct high IDs for Qwen2 and 19,393 for Qwen3. No throughput measurement was made.

### Direct GPT-2 and SmolLM2 input

The packed GPT-2 and SmolLM2 encoders validate and process UTF-8 slices without constructing a String. This applies to both `Tokenizer` and reusable `TokenEncoder` calls for IDs and counts. A definition that fails packed eligibility still uses strict decoding. Inspect `tokenizer.utf8Path(options)` for the prepared definition.

Special spellings retain global longest-first priority and vocabulary-ID tie order. User-defined tokens remain active with control parsing disabled. An unrepresentable byte reports the start of its scalar relative to the slice. Malformed UTF-8 takes precedence. Explicit missing-byte skipping uses byte-level reference merges on affected fragments so dropped bytes cannot join previously separated pieces.

The [fixture builder](../../qualification/profiles/smollm_fixture.py) checks a pinned local SmolLM2-135M tokenizer JSON and writes a temporary vocabulary-only GGUF for the b12977 comparison. This tests the GGUF rules and does not add automatic loading of the original JSON configuration. No model download or weights are needed for this conversion.

The two direct paths matched llama.cpp on 32,000 ID sequences and 64,000 decodes across scalar and vector JVMs. Each of the four runs also checked 1,546 UTF-8 slices on a reusable encoder with a shared word table. The suite includes invalid ranges, malformed sequences and recovery. The Java tests compare both families against the independent String reference on 600 generated slices, including overlapping specials and missing bytes. No throughput change has been measured.

### Native reference results

| llama.cpp build | Fixture runs | ID sequences | Decodes | Token piece comparisons |
| --- | ---: | ---: | ---: | ---: |
| b12977, 1579b0254527 | 14 | 112,000 | 224,000 | 2,722,594 |
| b13368, 7b923e60a | 8 | 99,080 | 198,160 | 1,758,998 |
| Total | 22 | 211,080 | 422,160 | 4,481,592 |

All comparisons matched. Each ID sequence also passed UTF-8 and count checks. Decodes passed streaming checks. Every vocabulary entry passed end-of-generation comparison. These cumulative coverage totals count each fixture once. They exclude repeat runs with the Vector API. The checks disable automatic BOS, exercise special parsing and rendering both ways and use generated inputs. No timing or inference is involved.

Falcon rejected 3,076 of 8,000 input and parsing combinations in strict mode, consistently across String and UTF-8. SmolLM2 rejected 1,834 of 8,000. The native comparison explicitly used `skipMissingBytes=true` for these two vocabularies. Skipping loses information. Keep strict mode for evidence and accounting.

After an offline build, point `LLAMA_SOURCE` to the built b12977 checkout and `LLAMA32`, `QWEN3` and `GPT_OSS` to the three pinned local files. Set `SMOLLM_JSON` to the pinned local SmolLM2-135M tokenizer JSON to include its fixture. Run the [coverage replay](../../qualification/profiles/check-coverage.sh) with `sh qualification/profiles/check-coverage.sh`. It checks the source commit and expects its matching libraries under `build/bin`. The b13368 runs use the [existing native replay](../../qualification/profiles/check-gemma.sh) with the options documented below.

Release qualification still needs a fresh separate Llama 3.1 file check. Standalone Llama 2, the real Phi-3 and Command-R vocabularies, and unrestricted vendor JSON layouts remain outside the verified scope.

## Compare the same evidence across models

Pass one raw prompt, such as `result.text()` from context assembly, to `ModelComparison`. This compares exactly the evidence already in that string. Check the original plan for omissions before claiming full evidence coverage. The caller supplies each deployment's context capacity, generation reserve and BOS policy. Include any other framing costs in the reserve or account for model-specific templates separately.

With prepared local tokenizers `llama` and `qwen` and a String `prompt`, this example allocates 50 input tokens.

```java
var catalog = ModelCatalog.referenceModels();
var budget = new Prompt.Budget(82, 32);
var targets = List.of(
        new ModelComparison.Target(new ModelCatalog.Model("Llama-3.2-1B-Instruct", "Q4_K_M"),
                llama, budget, false),
        new ModelComparison.Target(new ModelCatalog.Model("Qwen3-0.6B", "Q8_0"),
                qwen, budget, false));
var report = ModelComparison.compare(catalog, prompt, targets);
for (var row : report.rows()) {
    System.out.println(row.model().name() + " " + row.status() + " " + row.remaining());
}
```

Use `ModelComparison.compareUtf8(catalog, bytes, offset, length, targets)` for a UTF-8 slice. Both paths disable special parsing and missing-byte skipping. The report retains counts and metadata only. Rows preserve input order and identify the supplied tokenizer definition. An alias resolves to its canonical model revision. Duplicate revisions are rejected. Matching definitions with the same BOS policy share a successful count within a comparison.

- `FITS` includes an exact fit. `OVER_BUDGET` retains the complete count and a negative remainder. No text is truncated.
- `UNPINNED`, `PIN_MISMATCH`, `MISSING_BOS` and `UNREPRESENTABLE_INPUT` have empty counts and remainders. Provide a trusted catalog for additional vocabulary pins. Malformed input fails the comparison.
- `report.fewestTokensThatFit()` returns every tied minimum among fits or an empty list. Token counts alone cannot establish model quality or inference cost.

The invented multilingual prompt in `PlanningReplay` used 50 tokens for Llama 3.2, 57 for Qwen3 and 48 for gpt-oss, with BOS disabled. All three fit the replay's 64-token input allowance. With the example's 50-token allowance, Llama fits exactly and Qwen needs seven more tokens.

## Cited context assembly

Use `ContextAssembler` when the caller has already retrieved and authorized evidence. This example reserves 64 of 256 tokens for generation. The instructions, question and F1 are mandatory. Assembly fails if these exceed the remaining 192 tokens.

```java
var source = new ContextAssembler.Source("log-r1", "The ferry arrived on Monday.");
var evidence = source.whole(new EvidencePlanner.Group("F1", 5, true, List.of()));
var result = ContextAssembler.assemble(tokenizer, new Prompt.Budget(256, 64),
        "Use the cited evidence.", "When did it arrive?", List.of(evidence),
        false, EvidencePlanner.Strategy.EXACT);
```

Read the raw prompt from `result.text()`, the verified token count from `result.plan().report().total()` and omissions from `result.plan().omitted()`. The assembler checks the complete encoding against the planned IDs and budget, including optional BOS. Literal control parsing stays off. Account separately for external chat wrappers or use a custom `EvidencePlanner` renderer that includes them.

- Give each document revision a unique key. Pass chunks from that exact text to `source.chunk(group, chunk)`. Offsets alone cannot establish origin. Each citation label must match `[A-Za-z0-9._:-]+`. Duplicate labels, duplicate ranges and conflicting texts for a revision are rejected.
- Utilities and dependencies govern selection. Exact search permits up to 16 optional groups after mandatory dependencies. Input order governs presentation. Consecutive selected ranges that overlap or touch within a revision share one block, with labels such as `[F1][F2]` before the excerpt. The assembler never inserts intervening unselected text.
- Use `result.citations()` to map each label to its revision and exact half-open UTF-16 ranges in the source and prompt. Marginal costs are per block under the first label. Keep prompts and citation metadata private. Authorization and validation of any model response remain caller responsibilities.

On the invented overlapping excerpts in `PlanningReplay`, separate blocks versus shared blocks used 196 versus 144 tokens on Llama 3.2, 201 versus 149 on Qwen3 and 196 versus 144 on gpt-oss. All labels were retained. This measures input size for one fixture. Savings depend on overlap and encoding.

## Attribute final tokens to source passages

Run this optional diagnostic on the assembled `result` above. Pass a `Prompt` instead to see literal part labels, part indexes and trusted IDs without the assembly layout.

```java
var trace = TokenAttribution.of(tokenizer, result);
System.out.println("Total " + trace.total() + ", shared " + trace.shared());
for (var kind : TokenAttribution.Kind.values()) {
    System.out.println(kind + " exclusive " + trace.exclusive(kind));
}
```

The Llama 3.2 fixture produced 19 tokens for the example. Four belonged exclusively to instructions, three to citation labels, four to evidence and five to the question. Three more touched multiple components. Sum exclusive counts plus shared once to recover the total. Marginal costs in `Prompt.Report` answer a different question about changes in length as each part is appended.

- Each entry in `trace.tokens()` corresponds to one final ID. Its hits identify every component it touches, including overlapping citations. All ranges are half-open UTF-8 byte offsets in concatenated literal text. Inserted BOS and trusted IDs have zero width. A token can cover just part of a Unicode scalar.
- Match a SOURCE component's label to `result.citations()` for the source revision and UTF-16 range. Subtract the component start from each hit position for byte offsets within that excerpt. Keep token IDs and labels private because IDs can reveal text.
- Exact attribution requires token pieces to reproduce the original bytes. Synthetic prefixes and lossy transformations can prevent alignment. In that case the diagnostic throws `IllegalStateException`. Ordinary counting remains available.

The overlapping excerpt replay found 55 shared tokens on each of three GGUF vocabularies. On the JSON replay input, eight profiles aligned exactly and four refused as expected. These observations apply to the fixtures and options tested.

## Incremental context assembly

Use one single-owner `ContextSession` per authorization scope. Pass the full ordered list of currently authorized candidates on each update. Omit an item to remove it, or replace it in the list to revise its text, dependencies or utility.

```java
var budget = new Prompt.Budget(256, 64);
var log = new ContextAssembler.Source("log-r1", "The ferry arrived on Monday.");
var note = new ContextAssembler.Source("note-r2", "It left at noon.");
var a = log.whole(new EvidencePlanner.Group("F1", 5, true, List.of()));
var b = note.whole(new EvidencePlanner.Group("F2", 2, false, List.of()));
try (var session = new ContextSession(tokenizer, "Use the evidence.", false,
        EvidencePlanner.Strategy.EXACT)) {
    session.update(budget, "When?", List.of(a));
    var added = session.update(budget, "When?", List.of(a, b));
    var removed = session.update(budget, "When?", List.of(a));
    System.out.println(added.reusedCounts() + " reused, " + added.freshCounts() + " fresh");
    System.out.println(removed.result().plan().report().total());
}
```

The tokenizer, BOS setting, instructions and strategy stay fixed. Each update reruns selection, builds current citations and verifies the final IDs. The planner can reuse an earlier count only when every literal part matches byte for byte. A changed question requires fresh counts. The counters exclude final accounting and verification. A failed update preserves the previous cache.

The session can retain sensitive prompt bytes, including candidates that were evaluated and omitted. Only the most recent successful update contributes entries to the next one. Each cache holds at most 256 entries and uses a 1 MiB allowance for UTF-8 bytes plus a 64-byte charge per part. This allowance excludes JVM overhead. Close the session when done or when access changes. Closing releases cache references. Caller-held results remain readable.

## Token-aware document chunking

Given a prepared `Tokenizer tokenizer`, a `String source` and `import org.dynamisengine.burrtoken.*;`, create independently encodable passages with up to 256 tokens each and up to 32 tokens of shared text.

```java
var options = new EncodeOptions(false, false);
var chunker = tokenizer.chunker(256, 32, TokenChunker.Boundary.PARAGRAPH, options);
for (var chunk : chunker.split(source)) {
    String passage = source.substring(chunk.utf16Start(), chunk.utf16End());
    int[] ids = tokenizer.encode(passage, options);
    if (ids.length != chunk.tokens() || ids.length > 256) throw new AssertionError();
}
```

[TokenChunker](../../src/main/java/org/dynamisengine/burrtoken/TokenChunker.java) returns immutable half-open ranges in the original document. Use `splitUtf8(bytes, offset, length)` for a strict UTF-8 slice. Byte offsets are absolute in that array. UTF-16 and Unicode scalar offsets are relative to the supplied document. For a String the byte offsets refer to its UTF-8 encoding. The ranges retain no source text. Even when normalization changes the encoded content, slicing the original preserves spelling and whitespace. To reconstruct the source, append each range from the previous end through its own end, starting at zero or the input byte offset.

- `TOKEN` applies the budget directly. `SENTENCE` prefers a sentence end recognized by the Java 25 root-locale break iterator. `PARAGRAPH` first looks for blank lines or U+2029 and falls back to sentence breaks. If a preferred break will not fit, the chunker can cut within a word. When the search reaches the end within budget, it keeps that remainder together.
- Cuts respect Java character boundaries, including combining sequences and CRLF. Recognized control and user-defined spellings are protected conservatively. Overlapping spellings may form a larger indivisible range.
- The full document's IDs guide candidate selection. Each emitted range is counted independently with the original options. A requested BOS consumes budget on every chunk. Reserve additional framing or template costs separately. Counts can change after slicing, so the search makes no promise of maximal fill or a minimum number of chunks.
- Overlap must be nonnegative and smaller than the positive budget. `overlapTokens()` counts the shared substring independently without automatic BOS. It may be smaller than requested, including zero, to allow forward progress. Empty input returns no chunks. Lossy byte skipping is refused. If no complete unit fits, the call fails with `LIMIT_EXCEEDED` at the first uncovered position.
- This API indexes one complete document in memory. Its working space grows with document length. The [collection streaming API](#streaming-a-document-collection) continues to enforce its own whole-document size cap.

The clean suite passed 117 Java tests. The development replays checked independently encoded ranges and overlap on 750 documents assembled from the JSON inputs and 18 cases per JVM configuration using installed Llama 3.2, Qwen3 and gpt-oss vocabularies. The tests cover normalized text, malformed input, special spellings, Unicode graphemes, long blank-line runs and source reconstruction. Retrieval quality and throughput remain unmeasured.

## Streaming a document collection

Given a prepared `Tokenizer tokenizer` and a local `Path directory`, the following example reads up to 32 independent UTF-8 documents per window, each up to 1 MiB. The enclosing method can throw `IOException`. The source determines order. Directory enumeration has no guaranteed sort order.

```java
var options = new EncodeOptions(false, false);
var stream = tokenizer.batch(2).stream(32, 1 << 20);
try (var paths = java.nio.file.Files.newDirectoryStream(directory, "*.txt")) {
    long delivered = stream.countFiles(paths, options, (first, counts) -> {
        long tokens = java.util.Arrays.stream(counts).asLongStream().sum();
        System.out.printf("First index %d, documents %d, tokens %d%n", first, counts.length, tokens);
        return true;
    });
    System.out.println(delivered);
}
```

[DocumentStream](../../src/main/java/org/dynamisengine/burrtoken/DocumentStream.java) accepts lazy iterables. Use `count` or `encode` for strings, `countUtf8` or `encodeUtf8` for byte arrays, `countSlices` or `encodeSlices` for byte ranges and `countFiles` or `encodeFiles` for paths. Every document has independent framing. Files are opened one at a time, read through EOF or one byte beyond the cap, and closed before delivery. Newlines and byte order marks remain input. Borrowed byte ranges and arrays are copied before requesting the next item. The caller closes the source iterable if needed.

Each callback runs on the calling thread with a zero-based global index and an owned `int[]` of counts or `int[][]` of IDs. Return false to stop before the next source access. The method returns the number of delivered documents, including the last accepted window. Source and sink exceptions propagate. A tokenizer or size rejection raises `DocumentStream.Failure` with a long document index and the original code, unit and document-relative position when available. Earlier windows remain delivered. No results from the failed window reach the sink.

Choose both positive limits to fit the workload. Their product bounds the logical UTF-8 payload per window. Allow additional space for Java strings, temporary file reads, arrays, token IDs, worker scratch space and anything the source or sink retains. The byte cap applies to each whole document. Oversized documents fail with `LIMIT_EXCEEDED`. There is no automatic splitting or truncation. For a single editable document see [TokenSession](#editing-and-offsets).

### Offline bounded-memory check

The clean Java 25 suite passed 110 tests. The [stream replay](../../qualification/profiles/StreamReplay.java) processed 8,192 invented 8 KiB documents (64 MiB total) with a 32 MiB Java heap, verified the counts and enforced a maximum of 32 outstanding documents. The JSON comparison checked streamed counts and IDs on 7,500 inputs. The planning replay checked both default and Vector API JVM configurations. These checks measure correctness and source read-ahead. They establish no throughput guarantee.

After building, run from the repository root with JDK 25 and Python 3.

```sh
out=$(mktemp -d "${TMPDIR:-/tmp}/burrstream.XXXXXXXX")
jar=target/burrtoken-2.0.0-SNAPSHOT.jar
python3 -B qualification/profiles/json-fixtures.py "$out"
javac -cp "$jar" -d "$out" qualification/profiles/StreamReplay.java
java -Xmx32m -cp "${jar}:$out" org.dynamisengine.burrtoken.StreamReplay "$out/byte.json"
```

## Independent document batches

Given a prepared `Tokenizer tokenizer` and `import org.dynamisengine.burrtoken.*;`, use `tokenizer.batch()` for sequential work. Set a positive worker limit for parallel calls. Each document is independent and receives the supplied options, including any requested BOS. Order is preserved. For a single document arriving in chunks, use [TokenSession](#editing-and-offsets).

```java
var options = new EncodeOptions(false, false);
var documents = java.util.List.of("First crossing.", "Second crossing.", "東京");
var batch = tokenizer.batch(2);
int[] counts = batch.count(documents, options);
int[][] ids = batch.encode(documents, options);
byte[] buffer = "firstsecond".getBytes(java.nio.charset.StandardCharsets.UTF_8);
var slices = java.util.List.of(new TokenBatch.Utf8Slice(buffer, 0, 5),
        new TokenBatch.Utf8Slice(buffer, 5, 6));
int[] byteCounts = batch.countSlices(slices, options);
```

The [batch API](../../src/main/java/org/dynamisengine/burrtoken/TokenBatch.java) also accepts `List<byte[]>` through `encodeUtf8` and `countUtf8`. Use `encodeSlices` or `countSlices` for ranges in shared buffers. Each range must contain complete UTF-8 scalars. Keep the input list and bytes unchanged until the synchronous call returns. Empty lists return empty arrays. Each returned ID array belongs to the caller. If only lengths are needed, count directly to avoid allocating per-document result arrays.

A batch handle can be shared. Worker limits apply per call and are capped by document count and available processors. One worker runs inline. Parallel calls create a temporary pool, distribute work by input index and join all workers before returning. Each worker reuses a private encoder and clears it on exit. Packed workers use a 128 KiB recent-piece table each, plus variable scratch space. Prefer sequential calls for small lists and split very large collections into bounded batches. The methods retain input references for the duration of a call and allocate results for the whole batch.

On a tokenizer rejection, no partial result is returned. Catch `TokenBatch.Failure` for the earliest failing document's zero-based `index()`, original `code()`, `unit()` and document-relative `position()`. For a slice the position is relative to the slice. Invalid slice ranges fail when constructed. Invalid options or parallelism are batch configuration errors.

The clean Java 25 build passed 104 tests. The offline JSON comparison checked ordered String and UTF-8 batch IDs and counts against the individual results for 5,500 inputs and two additional 1,000-input converted vocabulary checks. The planning replay checked 60 document and option combinations across Llama 3.2, Qwen3 and gpt-oss in both JVM configurations. These are correctness checks. Batch throughput and allocation measurements remain open.

## Automatic file and directory loading

Supply a local `Path` to a file or to a directory containing exactly one `tokenizer.json` or `*.gguf` candidate. Discovery is nonrecursive. Ambiguous directories require an explicit file. GGUF magic selects the binary reader. Other files must parse as strict UTF-8 tokenizer JSON. No runtime dependencies, network resolution, model execution or configuration sidecars are involved.

```java
var tokenizer = Tokenizer.load(java.nio.file.Path.of("model-directory"));
int[] ids = tokenizer.encode("A quiet crossing.", new EncodeOptions(false, true));
```

Use `Tokenizer.load(path, expectedDefinitionId)` to enforce a trusted tokenizer pin. Use `Tokenizer.loadExperimental(path)` or its pinned overload for the experimental families. Experimental GGUF still requires a catalog match or a caller pin. Experimental JSON requires explicit opt-in and accepts matching pipeline shapes without a catalog pin. Prefer the pinned overload when deploying. JSON import supports the following limited profiles.

| Profile | Required configuration |
| --- | --- |
| Byte-level BPE | GPT-2 ByteLevel with regex and no added space prefix, or the exact Llama 3 split sequence with whole-word lookup. String and pair merge formats are accepted. |
| Qwen-style BPE | Exact Qwen single-digit split followed by ByteLevel without regex or prefix. Requires end-of-text and uses im-end for EOS when declared. |
| Experimental Mistral Tekken | Exact Unicode case-aware split followed by ByteLevel without regex or prefix. Requires `<s>` and `</s>`. Honors `ignore_merges`. |
| Experimental Gemma-style BPE | Replace ASCII spaces with U+2581, no pre-tokenizer, ranked merges, all 256 byte fallback pieces, reverse replacement followed by ByteFallback and Fuse. Requires explicit `<unk>`, `<bos>` and `<eos>`. |
| Experimental WordPiece | Uncased BERT with accent stripping, Chinese splitting, `##` continuations, 100-character limit and explicit PAD, UNK, CLS and SEP controls. |
| Experimental Unigram | Metaspace with U+2581, always prepend, split enabled, an unknown ID and explicit end control. Repeated spaces are preserved. |

Use trusted local files. JSON input is limited to 64 MiB, 32 nesting levels, four million values and 4,096 added tokens. The reader rejects duplicate keys, invalid UTF-8, unsupported pipelines, non-special additions, trimming rules, active padding or truncation and byte fallback outside the specified Gemma pipeline. It never compiles file-supplied regexes. Supported added tokens must be literal, unnormalized specials. See the [profile checks](../../src/main/java/org/dynamisengine/burrtoken/HuggingFaceDefinition.java) for exact constraints.

BurrToken keeps its own raw encoding, normalization and decoding contract. Pass `parseSpecial=true` for literal controls. Use `addBos` explicitly and append any required SEP or EOS yourself. Templates do not execute, pair processing and chat rendering are outside the loader. Llama uses begin-of-text and end-of-text controls. A GGUF configured for end-of-turn can have a different pin. GPT-2 uses end-of-text for both controls when present. Requesting BOS without a defined ID fails. WordPiece and Unigram JSON have separate identity schemas. Unicode edge cases, unknown pieces, overlapping controls and decoded spacing may differ from Hugging Face.

Qwen and Tekken accept no normalization or a single NFC, NFD, NFKC or NFKD operation. Normalization runs after literal special matching and before splitting each remaining span. The selected form participates in the definition ID. Normalized profiles require full UTF-8 byte coverage. When normalization changes bytes, lossless alignment refuses to invent source offsets. Use the Java 25 runtime for the tested Unicode behavior.

General JSON BPE treats only explicitly declared specials as controls. The GGUF rule that promotes certain token spellings would incorrectly promote an ordinary Qwen `</s>` vocabulary entry. The GPT-2 JSON profile now has a distinct identity from older development snapshots. Recheck its pin when upgrading. The Gemma JSON profile also has its own identity because merges can cross newlines.

### Session and consumer checks

The clean Java 25 session build passed 94 tests. The JSON replays below passed again. A separate local smoke check loaded the existing LiteraryNLP adapter classes with the snapshot. Eight invented inputs each matched the direct count API for Llama 3.2 and Qwen3. The adapter continued to refuse gpt-oss because it lacks a verified reference pair. Four public Tomoe raw token examples matched on the Llama definition. Tomoe pins its deployed jar by checksum. These checks leave both applications on their current versions. Adoption still requires consumer qualification and updated artifact pins. No speed measurement was taken.

### Offline JSON development replay

The clean Java 25 build passed 93 tests. With a local Python installation of `tokenizers` 1.0.0, the [comparison](../../qualification/profiles/check-json.py) matched all 5,500 invented inputs for String IDs, UTF-8 IDs and both count paths. This includes 500 cases each for invented ByteLevel, WordPiece, Unigram, Tekken, Gemma and four Qwen normalization configurations, plus 1,000 for a local Llama 3 JSON. The fixtures share inputs.

A separate local development check reused the installed Qwen3 and Mistral Nemo GGUF vocabulary and merge tables in temporary JSON configurations. Both matched on 1,000 invented inputs each after correcting the control-token issue above. These conversions exercise larger tables. Original vendor JSON files for the three new families remain unverified. The comparison disables automatic framing. It covers neither general Hugging Face equivalence nor performance.

After the offline build, run the following with the optional local Llama file. Omit the last argument to run just the invented fixtures.

```sh
python3 -B qualification/profiles/check-json.py "$LLAMA_TOKENIZER_JSON"
```

## Load a tokenizer from a local GGUF

With a local `Path file` and a method that can throw `IOException`, load once and reuse the tokenizer.

```java
var tokenizer = GgufTokenizer.load(file);
byte[] bytes = "A quiet crossing.".getBytes(java.nio.charset.StandardCharsets.UTF_8);
int count = tokenizer.countUtf8(bytes, 0, bytes.length, new EncodeOptions(false, false));
```

- `load(file)` selects an established GPT-2, SmolLM, Qwen2, GPT-4o or Llama 3 byte-level profile from metadata. Use `load(file, expectedDefinitionId)` to require an independent schema-qualified pin. A successful parse alone gives no model provenance.
- `loadExperimental(file)` accepts the cataloged definitions for Gemma 3, Gemma 4, LLaVA, Mistral Nemo, Mistral Small, the two BERT embedding models and eight b12977 vocabulary fixtures. It checks the definition against the experimental catalogs. The two embedding models share a tokenizer. Their weights remain distinct.
- `loadExperimental(file, expectedDefinitionId)` uses the caller's trusted pin instead of the catalogs. This also supports the limited T5-format Unigram fixture below. Obtain pins independently of the file being checked. Keep using explicit definitions for Phi-3 and invented Command-R tests.

The [reader](../../src/main/java/org/dynamisengine/burrtoken/GgufMetadata.java) supports little-endian v2 and v3 with at most 65,536 metadata fields and a 128 MiB header and metadata budget. It skips unrelated fields, stops before tensor descriptors and closes the file. It never renders a template or runs a model. The pin covers the effective tokenizer definition only. Callers still control framing and special parsing.

Use trusted local files. Unsupported layouts, nested arrays, unknown `tokenizer.ggml.*` fields, precompiled normalization maps and malformed metadata can raise `IOException`. Definition validation and pin checks retain the existing `TokenizerFailure` codes. No fallback guesses from filenames.

### Loader verification

The offline Java 25 build passed 82 tests. The three replay programs below independently build manual definitions, check identities and exercise the loaded tokenizers. Ten installed GGUF files and one invented Unigram fixture matched. Llama 3.2, Qwen3 and gpt-oss passed 60 planning cases in total. The other eight runs matched llama.cpp b13368 across 99,080 encodes and 198,160 one-shot decodes. These are shared development inputs with repeated option combinations. The packaged 1.1.0 consumer, scalar, vector, UTF-8 and count checks also passed. No performance measurement was made.

## Unigram and WordPiece development check

The opt-in subword APIs share an immutable vocabulary trie and the existing strict String and UTF-8 entry points. Use the existing tokenizer for IDs, counts, streaming decode, incremental edits and budget planning. Text normalization can be irreversible. Alignment refuses non-reversible spans and synthetic prefixes.

### Uncased BERT WordPiece

Use `TokenizerDefinition.experimentalWordPiece(pieces, types, cls, sep, unknown, padding)` with ordered GGUF strings and types. Initial pieces use the U+2581 marker and continuation pieces are bare. Convert a classic vocabulary with `##` continuations before use. The Java 25 profile follows the tested llama.cpp uncased behavior, including Unicode decomposition, lowercasing, punctuation and ideograph splitting. A failed continuation replaces the entire word with the unknown ID. Raw pieces can include a leading space. Native decoding applies punctuation cleanup. This profile does not implement a generic configurable Hugging Face normalization pipeline.

Both inspected GGUF files share the same 30,522-entry definition. Resolve either `mxbai-embed-large` or `nomic-embed-text` at tokenizer revision `bert-30522` through `ModelCatalog.experimentalEmbeddingModels()`. The model name comes from the caller. The pin covers the tokenizer only. For an already prepared WordPiece tokenizer, this example budgets an explicitly framed single sequence.

```java
var request = new Prompt(Optional.of("bert-single"), true, List.of(
        Prompt.Part.text("body", "A quiet crossing."),
        Prompt.Part.trustedId("separator", tokenizer.eosTokenId())));
int tokensIncludingClsAndSep = request.count(tokenizer);
```

The BOS option inserts CLS. Add a trusted SEP explicitly when required by the consumer. The library does not infer model framing, padding length or attention masks.

### Unigram

Use `TokenizerDefinition.experimentalUnigram(pieces, types, scores, bos, eos, unknown)` for a T5-style vocabulary with space escaping, a dummy prefix and repeated ASCII space collapse. The Viterbi path maximizes total score, retaining the first predecessor on ties. Unknown scalars receive a penalty ten below the minimum vocabulary score and adjacent unknown spans coalesce. In the invented vocabulary, `abc` selects `▁a` plus `bc` because their combined score exceeds that of the longer `▁abc` piece.

This increment excludes byte fallback and precompiled normalization maps. Check those requirements in the caller's metadata before constructing a definition. The [invented GGUF generator](../../qualification/profiles/unigram_fixture.py) exercises segmentation and native interoperability. A real T5 or other production Unigram checkpoint still needs separate qualification.

### Reproduction and scope

The clean Java 25 suite passed 75 tests. The [subword replay](../../qualification/profiles/SubwordReplay.java) compared 7,000 generated inputs per fixture, with special parsing off and on, rendering off and on, streaming and one-shot decoding, count and UTF-8 parity, token pieces and end-of-generation flags. Both installed BERT vocabularies and the invented 23-piece Unigram fixture passed. Across these three runs, 42,000 ID sequences and 84,000 decode comparisons matched the installed llama.cpp b13368. This development check uses no inference. Native ID comparisons exclude automatic BOS. The corpus is shared across runs and the two embedding models have identical tokenizer data.

After building, set `LLAMA_PREFIX` and `GGML_PREFIX` to the installed native library prefixes. Supply trusted local paths only.

```sh
sh qualification/profiles/check-gemma.sh --unigram-fixture
sh qualification/profiles/check-gemma.sh --wordpiece "$MXBAI_GGUF"
sh qualification/profiles/check-gemma.sh --wordpiece "$NOMIC_GGUF"
```

## Additional opt-in vocabulary checks, 23 December 2026

The Java 25 offline build passed 70 tests. The original 1.1.0 consumer and scalar, vector, UTF-8 and count replays passed on the packaged snapshot. This development replay used installed llama.cpp b13368 with vocabulary-only loading. Existing b12977 release evidence remains separate.

| GGUF vocabulary | Rules | Inputs | Token IDs in vocabulary |
| --- | --- | ---: | ---: |
| Gemma 3 1B IT | Scored SentencePiece | 10,434 | 262,144 |
| Gemma 4 12B coder variant | Raw Unicode ranked BPE | 4,044 | 262,144 |
| Mistral Nemo 12B | Tekken | 5,020 | 131,072 |
| Mistral Small 3.2 24B | General reference path with Llama splitting | 5,020 | 131,072 |
| LLaVA 13B | Prefix-enabled scored SentencePiece | 4,022 | 32,000 |

The comparison found zero differences for 57,080 encodes, 114,160 one-shot decodes and their streaming equivalents, 1,636,864 rendered or hidden piece comparisons and 818,432 end-of-generation flags. Each vocabulary uses 4,000 synthetic texts, 20 fixed cases and every control and user-defined spelling embedded in ordinary text. Counts include repeated texts across models. The native ID comparison disables automatic BOS. The Java checks compare counts and UTF-8 IDs with String encoding. Run the offline command below once per trusted GGUF. The script checks the exact definition pin before comparison.

- `TokenizerDefinition.experimentalGemma4` takes an ordered merge table. It separates newline runs and applies raw Unicode merges in rank order. Its schema is distinct from scored SentencePiece.
- `TokenizerDefinition.experimentalBpe` accepts `tekken` and `llama-bpe` explicitly on the reference path. The ordinary Llama 3 constructor retains its original validation and packed path. Supply `clean_spaces=false` for the tested Nemo fixture and `true` for Small 3.2. Small initially matched IDs but differed on 1,679 decoded outputs with cleanup off. A further 5,020 independently generated punctuation and contraction inputs passed after the correction. The replay uses the byte-level default of no synthetic prefix when that setting is absent.
- `ModelCatalog.experimentalRankedModels()` supplies these three vocabulary pins. `experimentalSentencePieceModels()` includes both Gemma 3 and the prefix-enabled LLaVA fixture. No weights, inference, model downloads or model-name guesses are required.
- `experimentalPhi3` handles ASCII whitespace stripping after applicable special tokens. The exceptions are `<unk>`, `<s>` and `<|endoftext|>`. The checks used an invented vocabulary with Phi-3 metadata. Real Phi-3 and standalone Llama 2 remain unqualified. Unigram fixture coverage is documented above.

## Experimental SentencePiece BPE and Gemma 3

The opt-in `TokenizerDefinition.experimentalSentencePiece` factory accepts ordered GGUF token strings, types, float scores, BOS and EOS IDs, the space-prefix setting and additional end-of-generation IDs. The versioned identity covers these inputs. The factory supports scored adjacent merges, space escaping, user-defined pieces, explicit controls and complete 256-byte fallback. Use the factory only for metadata known to follow those rules. Use the dedicated factories above for Phi-3 whitespace handling or Gemma 4 raw-text BPE.

The existing String, UTF-8, counting, session and decoding APIs use the reference implementation. UTF-8 slices are checked strictly and decoded before merging. Raw byte alignment fails closed for synthetic space prefixes or non-reversible transformations such as literal U+2581. Gemma 3 disables synthetic prefixes. With prefixes enabled, native decoding strips at most one initial space from the first token, including across streaming calls. A hidden leading control still occupies the first token position.

[GemmaReplay](../../qualification/profiles/GemmaReplay.java) shows how to prepare the pinned `gemma-3-1b-it` / `Q4_K_M` vocabulary through `ModelCatalog.experimentalSentencePieceModels()`. This checks the effective tokenizer definition only. The default catalog and existing family selection remain unchanged.

### Local correctness evidence, 23 December 2026

The clean Java 25 build passed 66 tests. Packaged scalar, vector and count replays passed against the existing 1.1.0 conformance jar. The separate native vocabulary-only comparison used the installed llama.cpp 1.2.0 build 13368, commit `7b923e60a`. It does not replace qualification against b12977.

| Gemma 3 check | Compared | Differences |
| --- | ---: | ---: |
| Input IDs with special parsing off and on | 20,868 | 0 |
| One-shot and matching streamed outputs, both rendering choices | 41,736 | 0 |
| Token bytes with special rendering off and on | 524,288 | 0 |
| End-of-generation flags | 262,144 | 0 |

The corpus contains 4,000 generated inputs, 20 fixed cases and all 6,414 control or user-defined spellings embedded in ordinary text. Input IDs were compared without automatic BOS. Unit tests also cover explicit BOS, prefix-enabled merging, tie order and overlapping special spellings using an invented vocabulary. Results apply only to the tested vocabulary and options. Performance remains unmeasured.

After `./mvnw -o clean verify`, set the local installation prefixes and GGUF path and run the [offline replay](../../qualification/profiles/check-gemma.sh). It needs Java 25, Python 3, a C++17 compiler and installed llama.cpp and ggml headers and libraries. It creates temporary comparison files and removes them on exit.

```sh
LLAMA_PREFIX="$LLAMA_INSTALL" GGML_PREFIX="$GGML_INSTALL" \
    sh qualification/profiles/check-gemma.sh "$GEMMA3_GGUF"
```

## BT-006 through BT-009 · implementation follow-up

### Count without returning IDs

Use `tokenizer.count(text, options)` or `tokenizer.countUtf8(bytes, offset, length, options)`. A reusable `TokenEncoder` provides the same calls and owns potentially sensitive scratch space. Clear it between users. Counts include the requested BOS and use the same validation and special-token handling as encoding. Packed paths still store intermediate IDs but skip final expansion and copying. General reference paths count emissions. The fallback for unpackable Llama definitions can still materialize IDs.

Sessions grow the byte buffer on demand. Count-only use avoids materializing open IDs. Reading IDs or inserting an explicit ID materializes any uncached suffix. See [editing and offsets](#editing-and-offsets) for prefix reuse. Use the original encode methods when the only goal is a complete ID sequence.

### Experimental byte-level BPE

`TokenizerDefinition.experimentalBpe(pre, flags, vocabulary, types, merges, bos, eos)` accepts `qwen35`, `starcoder`, `mpt`, `command-r`, `refact`, `falcon`, `deepseek-coder` and `deepseek-llm`. Supply an explicit `clean_spaces` flag. This opt-in uses the general reference path. The ordinary constructor continues to reject these names. No model revisions were added to the reference catalog. Scored SentencePiece BPE has a separate experimental path above. Gemma 4 raw-text BPE is now available through its dedicated experimental factory.

[SurveyTest](../../src/test/java/org/dynamisengine/burrtoken/SurveyTest.java) records a differential check against the earlier Java survey implementation with its b12977 profile table and character flags. Each rule set used an invented vocabulary containing all bytes followed by all ordered byte pairs in numeric order. Each of 400 seeded inputs per profile contributes one byte of token count followed by little-endian 32-bit IDs to the SHA-256 digest. All 3,200 inputs matched. The [coverage audit](#tokenizer-coverage-audit) adds native results for seven of those rule sets.

### Planner and correctness checks

The planner now reuses one request-local encoder. Exact search visits larger masks first and prunes a subtree only when its maximum utility is strictly lower than the best feasible utility. Equal scores still compete on size and original mask order. Work remains exponential in the worst case.

[CountReplay](../../qualification/scalar/CountReplay.java) uses the existing conformance suite. Compile with ScalarParity against the snapshot runtime and staged 1.1.0 conformance jar. Supply the definition directory and pinned identity used by BurrSubject. Run with and without the incubator vector module. The original consumer can still be compiled against 1.1.0 and run unchanged. These checks exercise correctness only. Benchmarking remains deferred and unscheduled.

## Development snapshot

The `2.0.0-SNAPSHOT` jar adds five opt-in APIs. The first snapshot at `9be95b7` retained all 25 staged 1.1.0 classes byte-for-byte. Subsequent changes share encoding logic with counting. The published shared planner roadmap from `bb4e009` is carried forward. The new context budget never changes vocabulary IDs or creates learned tuples.

### Model binding and prompt accounting

Given a caller-loaded `TokenizerDefinition definition`, import `org.dynamisengine.burrtoken.*` and `java.util.*`.

```java
var model = new ModelCatalog.Model("Qwen3-0.6B", "Q8_0");
var tokenizer = ModelCatalog.referenceModels().resolve(model, () -> definition).requireMatch();
var budget = new Prompt.Budget(4096, 512);
var prompt = new Prompt(Optional.empty(), false, List.of(
        Prompt.Part.text("instruction", "Find the date.\n"),
        Prompt.Part.text("evidence", "The ferry arrived on Monday.")));
var report = prompt.account(tokenizer, budget);
int[] ids = prompt.ids(tokenizer);
if (report.remaining() < 0) throw new IllegalStateException("Over budget");
```

The reference catalog pins four tokenizer variants recorded in [profile qualification](../../qualification/profiles/README.md). A pin match verifies the effective tokenizer definition only. Callers verify weight provenance, model identity and template version separately. Construct a custom catalog with trusted, revision-specific bindings and aliases for additional models. A missing definition, unknown rules or a pin mismatch provides no tokenizer. Unpinned supported definitions remain available for exploratory raw encoding. Invalid definitions raise errors. The catalog performs no I/O.

Use `Part.utf8(label, bytes, offset, length)` for complete, strictly valid byte slices. Each part owns a copy. Literal parts use parseSpecial=false with normal family rules including user-defined vocabulary items. Pass trusted template IDs with `Part.trustedId` only from validated template code. Choose either automatic BOS or an explicit initial BOS. The caller supplies a rendered template identity through the optional string. Without one the report is raw. Marginal costs depend on order, may be negative, and sum with the initial BOS count to the exact input size. Use `count` when only the total matters. Never assume a server adds no other tokens.

### Editing and offsets

`TokenSession` is single-owner. Use try-with-resources. `feed` accepts arbitrary UTF-8 chunk boundaries. A false result requires more bytes or `discardPending()` before reading IDs or making edits. Finish with end=true, even for a zero-length final chunk. An invalid edit leaves prior state intact. Replace a half-open byte interval with `replace` or `replaceUtf8`. Undo an append by replacing its interval with empty text. An inserted trusted ID seals prior tokens. Changes re-encode the affected suffix or the whole open run. Identical replacements and chunks containing only an incomplete scalar skip recounting. End insertions reuse the append buffer. Repeated `ids()` calls reuse a private copy of the open IDs until the next successful text change or seal. Each result is independent. Count-only calls do not populate this cache. Tiny chunks on long unsealed runs can still cost quadratic time. Buffer chunks when possible. Closing clears current buffers without guaranteeing secure erasure of historical copies.

#### Stable prefix reuse

The established Llama 3, GPT-2, SmolLM, Qwen2 and GPT-4o byte-level profiles and the GPT-2 JSON profile can retain a prefix. Their split rules end a piece between an ASCII letter and a following ASCII space or LF. The separator stays in the editable suffix so it can combine with subsequent text. Reuse is disabled if any active special spelling contains either separator. User-defined tokens count as active even with special parsing off. Other pipelines, including normalized JSON profiles and SentencePiece, retain whole-run encoding.

After more than 256 new bytes, the session searches the final 256 bytes for a boundary at least 256 bytes beyond the last checkpoint. This window limits search work. It imposes no limit on how far a merge can reach. An edit at or before the separator invalidates the checkpoint. Failed split counts retry the full run to preserve error precedence and byte positions. Counts can advance ahead of the private ID cache. Reading IDs then encodes from the last materialized checkpoint and returns an independent array. Long stretches without suitable boundaries can still require full recounts.

The clean Java 25 build passed 99 tests. The [planning replay](../../qualification/profiles/PlanningReplay.java) compared counts and IDs with fresh encodings across 240 appends each on Llama 3.2, Qwen3 and gpt-oss with special parsing off and on. The default JVM and the JVM with the Vector API enabled each passed all 720 updates. Each vocabulary used the same invented input. Of 760,536 cumulative bytes across those 240 full recounts, 745,080 were already covered by checkpoints. This figure excludes initial loading, output copying and ID materialization. It measures byte coverage only. Timing remains open.

`TokenAlignment.ofUtf8` returns absolute half-open byte ranges in the backing array and slice-relative UTF-16 and scalar ranges. For String input use `of`. Character ranges include all intersecting scalars, so neighboring tokens can overlap in character coordinates. Inspect the partial flags before cutting text. Automatic BOS has a zero-length span. An explicitly parsed special consumes its actual spelling. Missing bytes, lossy options and non-reversible token mappings fail closed.

### Evidence selection

Supply authorized units in desired source order. Group inseparable evidence and citations under one ID. Dependencies must precede dependents. Mark required groups and provide a deterministic renderer that includes the complete wrapper for every selected ID list. The planner cannot verify authorization, source fidelity or the caller's template. The returned prompt retains the selected text. Avoid logging IDs, labels or reports containing private metadata.

```java
var groups = List.of(new EvidencePlanner.Group("date", 5, true, List.of()),
        new EvidencePlanner.Group("detail", 2, false, List.of("date")));
var evidence = Map.of("date", "Monday.\n", "detail", "The ferry was early.\n");
var plan = EvidencePlanner.select(tokenizer, budget, groups, selected -> {
    var parts = new ArrayList<Prompt.Part>();
    parts.add(Prompt.Part.text("task", "When did the ferry arrive?\n"));
    for (var id : selected) parts.add(Prompt.Part.text(id, evidence.get(id)));
    return new Prompt(Optional.empty(), false, parts);
}, EvidencePlanner.Strategy.EXACT);
int[] selectedIds = plan.prompt().ids(tokenizer);
```

EXACT maximizes summed nonnegative utility over up to 16 optional groups after mandatory closure. It breaks ties by fewer tokens then smallest input-order bit mask. GREEDY tries high utility first, breaking ties by input order. It can miss combinations and does not retry earlier rejections. Omissions describe adding a group to the final selection. For GREEDY, `FITS_AFTER_LATER_SELECTION` means an earlier rejected group now fits. For example, in the test vocabulary, `the` costs two tokens but a later choice that prefixes a space makes ` the` one token. The planner keeps the single-pass choice. Both strategies reject mandatory overflow and recheck the final rendering. In an invented four-token case greedy chose one four-token group worth five points. Exact selected two smaller groups worth six together. The score represents caller priorities only.

Pass `EvidencePlanner.Strategy.GREEDY_RECONSIDER` to keep the first greedy selection and retry earlier rejections in the same priority order. Each accepted addition includes its dependencies and must fit the fully rendered prompt after reserves. A later addition can make another retry worthwhile, even with zero remaining tokens. In the space example this recovers both groups for one token.

Use a deterministic renderer. Each pass ends the search or shortens the prefix to reconsider, so the strategy needs at most quadratic candidate evaluations. It never evicts a group and can still miss a better combination. Use EXACT for optimal utility within its group limit. Existing callers can keep GREEDY for one pass. Exhaustive switches over Strategy need a case for the added enum value.

### Bounded evidence selection

Pass `EvidencePlanner.Strategy.BOUNDED` when optional evidence may be exchanged and the 16-group EXACT limit is too small. The planner keeps GREEDY as its starting result. It retries earlier omissions once, then tries removing one optional group and its dependents at a time from the original greedy selection. Each trial refills in descending utility order with ties in input order. Only fully rendered candidates that fit the reserved budget can win. Higher utility wins, then fewer tokens, then the first result encountered. Required groups and their dependencies always stay.

The search allows at most `BOUNDED_EXTRA_EVALUATIONS` (256) additional candidate renderings. Mandatory rendering, the ordinary greedy pass and one final check per omitted group are separate. This limit bounds extra renderings only. A group marked `FITS_WITH_SELECTION` fits alongside the returned groups, even though the search left it out. Handle both new enum values in exhaustive switches.

In the original 38 feasible invented cases BOUNDED matched exact utility. A separate six-token counterexample illustrates the limit. Two three-token groups worth four each prevent a single exchange from reaching three two-token groups worth three each. BOUNDED returns eight points and EXACT returns nine. Use EXACT when optimality is required within its supported size.

### Evidence planner diagnostics

Call `EvidencePlanner.selectWithDiagnostics(tokenizer, budget, groups, render, strategy)` for the same selection with an explanation. Use `plan()` for the ordinary result and `mandatoryIds()` for required groups and their transitive dependencies. Compare `firstPass().orElseThrow().selected()` when the first pass is present with the final IDs to see which groups were added or exchanged. `utilityGain()` measures the change in caller-supplied points since that first pass. EXACT leaves both optionals empty because it runs no greedy pass.

`remainingTokens()` accounts for reserves. For each omission, `tokensIfAdded()` gives the entire prompt size after adding that group with dependencies to the final selection. Compare it with `budget.available()` to see the shortfall. For example, a nine-token candidate with five available needs four more tokens. Each entry describes one independent addition.

`searchEvaluations()` counts rendered search candidates, including `extraEvaluations()` for retries or bounded exchanges. The mandatory rendering and final omission checks are separate. Diagnostics reuse those checks. `truncated()` is true only when the bounded limit prevented a further evaluation. A completed heuristic search can still miss the optimum. Keep diagnostics local when group IDs or prompt contents are sensitive.

### Initial snapshot verification at `9be95b7`, 23 December 2026

- Offline Java 25 clean build passed 54 tests. This includes 24 independently enumerated six-group budgets, split UTF-8 chunks, invalid edits, randomized replacements, protected IDs and dynamic wrappers.
- A consumer compiled against the staged 1.1.0 jar ran against the snapshot. Both scalar and vector replayed 2,660 pinned encodes, 5,320 decodes and 128,256 pieces per mode. Each of three UTF-8 paths per mode passed 2,660 pinned encodes, 3,094 String comparisons, 2,447 refusals and five range checks.
- [PlanningReplay](../../qualification/profiles/PlanningReplay.java) checked 20 invented cases each on the recorded Llama 3.2, Qwen3 and gpt-oss vocabularies. This is an internal comparison with full encoding. The existing [oracle results](../../qualification/profiles/README.md) are historical.
- Run the following after an offline build with the three trusted local GGUF paths set. Only tokenizer metadata is needed.

```sh
out=$(mktemp -d)
javac -cp target/classes -d "$out" qualification/profiles/ProfileCheck.java qualification/profiles/PlanningReplay.java
java -cp "target/classes:$out" org.dynamisengine.burrtoken.PlanningReplay "$LLAMA32" "$QWEN3" "$GPT_OSS"
```

The coverage audit above updates native reference results. Additional families, real consumer adoption and controlled performance measurements remain open. No speedup or universal coverage is claimed.

## Core contract

BurrToken remains a standalone, high-performance Java 25 tokenizer. Keep the JDK-only core, existing Java and module names, original APIs, packed scalar and vector paths, reference paths, reusable encoder and optional word table. Tokenizer-only users must pay no planner, metadata lookup, tracing or alignment cost. Keep both String and UTF-8 slice inputs first-class on Tokenizer and TokenEncoder. Preserve strict byte positions relative to the slice, recovery after errors and clear(). Packed Llama, GPT-2, SmolLM2, GGUF Qwen2 and GPT-OSS profiles support direct bytes. Other profiles may use strict decoding until a direct path qualifies.

Aim to cover every model through verified tokenizer definitions. Track coverage by model revision, definition identity, rules, special IDs, options and reference implementation. The [current matrix](../../README.md#supported-tokenizer-families) defines the starting scope. Distinguish verified exact, supported rules with unverified model binding, unsupported rules and unavailable metadata. Expose the actual encoder path independently of correctness. Never guess a tokenizer from a model name.

## Original delivery goals

1. **BT-001 · Resolution and coverage.** Resolve caller-supplied metadata to an immutable prepared tokenizer with expected definition identity. Keep container readers and registries optional and offline. Test aliases, conflicting metadata and unknown profiles. Prioritize SentencePiece families and new Qwen variants against pinned oracles. Require exact IDs, control handling and byte errors before advertising each revision.
2. **BT-002 · Accounting.** Accept caller-rendered input, exact options, definition and template identity. Report whole-input count, required overhead, signed marginal costs in declared order, output reserve and remaining space. Include BOS once according to options. Keep trusted control IDs separate from literal evidence. A missing chat template permits a raw input count only. The inference engine owns rendering and actual usage reporting.
3. **BT-003 · Incremental counting.** Establish full re-encoding as the reference. Reuse prefixes only at proven stable boundaries for each profile. Fall back to recounting when uncertain. Compare every append, replacement and rollback with a fresh encode, including partial UTF-8 chunks, special strings, long runs and changed suffixes. Test exact token IDs as well as totals.
4. **BT-004 · Source alignment.** Offer opt-in half-open UTF-8 byte ranges with explicit UTF-16 and code point projections. Mark partial scalars, inserted tokens and non-invertible normalization. Preserve source offsets across slicing. Validate multilingual text, combining marks, emoji and byte fallback. Consumers own citations, permissions and source provenance.
5. **BT-005 · Evidence selection.** Accept complete, authorized units, caller priorities, mandatory groups, dependencies and output reserve. Return selected and omitted IDs, reasons and exact final cost. Require a feasible mandatory rendering. Keep ties deterministic and verify the final rendering after every selection. Compare heuristics against exhaustive small cases and report missed utility. Keep the shared dynamic tuple planner independent. Its rule budget and the model context limit have different units.

## Earlier test-only UTF-8 trial

Run `./mvnw -o clean verify` with JDK 25 and cached dependencies. [Utf8Budget](../../src/test/java/org/dynamisengine/burrtoken/Utf8Budget.java) and [EncoderTest](../../src/test/java/org/dynamisengine/burrtoken/EncoderTest.java) exercise BT-002 and BT-005 using invented byte slices. Required prefix and suffix surround priority-ordered optional units. Each unit carries its separators. The trial validates complete slices, uses TokenEncoder.encodeUtf8, refuses lossy or parsed-control inputs and clears scratch state. Adding a unit can cost zero when tokens merge at its boundary.

This greedy reference copies and recounts each candidate. It can take quadratic time and makes no optimality or throughput claim. It assumes a fixed literal wrapper. Dynamic templates require a fresh caller rendering. No trial classes ship in the runtime jar.

## Original release gates

For 2.0.0 the owner moved performance measurement to a separate post-release evaluation. Correctness and reproducible packaging remain release requirements. Publish measurements against their exact JAR hashes. Any code improvements require a new version.

- Replay pinned conformance, oracle and consumer checks on every retained profile. Require zero ID differences for both input forms. Check source and binary compatibility with 1.1.0 clients.
- Freeze paired workloads and noise thresholds before timing. Compare the actual 1.1.0 and candidate jars on identical hardware with idle cores. Cover short requests, 4K and 32K documents, multilingual inputs, repeated edits, cold and reused encoders, scalar and vector. Report throughput, latency percentiles, allocation and retained memory separately by profile and input. Investigate any repeatable core regression beyond measured noise before release.
- Measure optional features separately. Check budget compliance, evidence retention, source fidelity and end-to-end cost. Publish model coverage gaps and distinguish reference counts from observed provider usage. Keep private input and prompts out of receipts.
