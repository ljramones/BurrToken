# BurrToken 2.2.0 user guide

Use BurrToken to count a request before sending it, prepare training documents or fit cited evidence inside a model's context window. All examples run locally with JDK 25. The library reads tokenizer data and never calls a model. Your application controls access, retrieval, chat formatting and generation.

## First run

Download the runtime JAR and checksums from [v2.2.0](https://github.com/ljramones/BurrToken/releases/tag/v2.2.0) or follow the [Maven installation](../README.md#install). From the repository root with the downloaded JAR in that directory, set `MODEL` to a trusted, supported GGUF file or tokenizer.json. A directory works when it contains exactly one candidate.

```sh
MODEL=/path/to/model.gguf
grep '  burrtoken-2.2.0.jar$' SHA256SUMS | shasum -a 256 -c - &&
  java -cp burrtoken-2.2.0.jar examples/QuickStart.java "$MODEL"
```

For a source build use `./mvnw clean verify` and `java -cp target/burrtoken-2.2.0.jar examples/QuickStart.java "$MODEL"`. The [complete program](../examples/QuickStart.java) prints a definition ID, the byte path, counts before and after editing, a citation count and a selection summary. On the tested Qwen3 0.6B Q8_0 vocabulary the first sentence uses six tokens and the edited text uses eleven. Counts vary with the tokenizer and options.

Pass an independently trusted definition ID as the second argument to require a match. A pin identifies tokenizer rules and tables. Verify model weights and templates separately. Never accept an unexpected pin simply because a new file loads.

## Encode once, count often

The snippets use `import org.dynamisengine.burrtoken.*;`, `java.nio.file.Path`, `java.util.*` and a method that can throw `IOException`. Use a shared immutable tokenizer and keep mutable encoders within a single trusted session.

```java
var t = Tokenizer.load(Path.of("model.gguf"));
var literal = new EncodeOptions(false, false);
String text = "The boat arrived at noon.";
byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
int count = t.countUtf8(bytes, 0, bytes.length, literal);
int[] ids = t.encode(text, literal);
String decoded = t.decode(ids, false);
System.out.println(t.encoderPath() + " / " + t.utf8Path(literal));
```

- The first option adds a beginning-of-sequence token (BOS). The second parses special spellings. Both are off here. `EncodeOptions.RAW` **adds BOS**. Use it only when the target requires it. Choose one source for BOS when a template already supplies it.
- Use `count` or `countUtf8` when the IDs are unnecessary. A complete byte slice must be valid UTF-8. Both direct and decode-first paths check it strictly. The optional JVM flag `--add-modules jdk.incubator.vector` enables eligible vector paths. Check the reported paths on the actual definition.
- For repeated calls use `var encoder = t.newEncoder()` and call `encoder.clear()` in a finally block. A shared WordTable belongs to one trusted job. Clearing scratch buffers cannot erase all past copies. Avoid logging prompt objects and group IDs.
- For committed token streams use `t.newDecoder(false)`, append each result of `accept` and append `finish()` once. A token can end inside a Unicode character. Decoding each ID separately can corrupt text.

## Fit a request

A 256-token context with 64 reserved for output leaves 192 for the entire rendered request. Include instructions, wrappers, separators, evidence and the question. Budget each model separately.

```java
var budget = new Prompt.Budget(256, 64);
var prompt = new Prompt(Optional.empty(), false, List.of(
        Prompt.Part.text("task", "Summarize the following.\n"),
        Prompt.Part.utf8("body", bytes, 0, bytes.length)));
var report = prompt.account(t, budget);
if (report.remaining() < 0) throw new IllegalArgumentException("Short by " + -report.remaining());
```

An empty template identity means raw text. To account for chat, render the actual template first and supply its identifier. Use `Part.trustedId` only for validated control IDs. Adjacent parts can merge, so marginal costs depend on order and may be negative. The whole prompt count decides fit. Compare it with observed server usage separately.

For a model choice use [ModelComparison](roadmap/BurrToken-2.0.0.md#compare-the-same-evidence-across-models) with pinned targets and the same text. Check every row's status. An unpinned or unrepresentable row has no reliable count. The fewest tokens need not mean the lowest price or the best answer.

## Choose evidence and keep citations

Use [QuickStart](../examples/QuickStart.java) for both built-in cited assembly and a custom renderer. Assign one stable revision per source text and one short unique group ID per authorized unit. List prerequisites earlier than dependents. A required group makes all its prerequisites mandatory. Mandatory overflow fails before optional selection.

| Choose | When to use it | Trade-off |
| --- | --- | --- |
| `EXACT` | Up to 16 optional groups after mandatory dependencies | Maximizes total caller utility, then prefers fewer tokens and the smallest input-order mask |
| `GREEDY` | One priority pass | Can miss a better combination |
| `GREEDY_RECONSIDER` | Keep every first-pass choice and reconsider earlier misses | More rendering when later choices enable merges |
| `BOUNDED` | Allow exchanges in a larger collection | Up to 256 extra candidate renders, with no optimality guarantee |

The renderer receives selected IDs in input order. Return a complete deterministic prompt for every candidate. Read `selectWithDiagnostics` for the first pass, utility gain, truncation and remaining tokens. EXACT has no greedy baseline. `tokensIfAdded()` gives the total cost of each independent addition with dependencies. Compare that number with the available budget, not the unused balance.

`ContextAssembler` returns the final text and citation ranges. Validate citations against their original revision. Use `TokenAttribution.of(t, result)` to identify shared tokens across components. Use a single-owner `ContextSession` in try-with-resources for related updates. Discard it when permissions change. The caller must filter unauthorized material before each call.

## Edit and split documents

- Use a `TokenSession` in try-with-resources for appends and replacements. Edit offsets are UTF-8 bytes within the open text. Inserting a trusted ID seals prior text. For partial byte chunks, `feed` returning false means more bytes are needed. Finish with the end flag set or discard the pending bytes. See [editing examples](roadmap/BurrToken-2.0.0.md#editing-and-offsets).
- `TokenAlignment.ofUtf8` returns half-open absolute byte ranges and slice-relative UTF-16 and code point ranges. Check partial-scalar flags before slicing. Automatic BOS gets a zero-width span. Lossy or non-reversible mappings are refused to protect offsets.
- For passages use `t.chunker(256, 32, TokenChunker.Boundary.SENTENCE, literal).split(text)`. Each chunk fits independently. Overlap is a ceiling. Extract text with `text.substring(chunk.utf16Start(), chunk.utf16End())`. Recount the final assembled prompt including any headings.
- `t.batch(2).count(List.of(text, decoded), literal)` keeps independent document counts in input order. For larger collections use [DocumentStream](roadmap/BurrToken-2.0.0.md#streaming-a-document-collection) with explicit window and byte limits. The sink can stop after a window. Preserve the first index to resume and avoid replaying accepted documents.

## Custom definitions and control subsets

Version 2.1.0 lets an application define byte-level BPE itself. Supply the vocabulary in GPT-2 byte-level spelling, token types (1 normal, 3 control, 4 user-defined, 5 unused for an absent byte), merges in rank order and BOS/EOS (or -1), then choose how ordinary text is split:

```java
var definition = TokenizerDefinition.customBpe(
        Splitting.none(),                  // or Splitting.family("gpt-2"), Splitting.pattern("\\p{L}+|\\p{N}|\\s+")
        java.text.Normalizer.Form.NFC,     // or null for none
        vocabulary, types, merges, bos, eos);
Tokenizer t = Tokenizer.prepare(definition);
int[] ids = t.encode(text, new EncodeOptions(false, true), Set.of("<|im_start|>", "<|im_end|>"));
```

- `Splitting.none()` merges all ordinary text between controls as one piece. `Splitting.family(name)` applies the rules of `gpt-2`, `smollm`, `qwen2` or `gpt-4o` exactly as a named definition does. `Splitting.pattern(regex)` takes a Java expression from your code, never from a file. Each match is a piece and so is the text between matches. Empty matches and matches that would divide a surrogate pair are ignored.
- Normalization applies to the ordinary text between recognized controls and needs a token for every byte. Control spellings are matched as written.
- Token types are used as given: no spelling is promoted to a control, as GGUF families do. The definition ID records the splitting, normalization and data, so it never equals a named family's ID. Custom definitions use the general encoder (`EncoderPath.REFERENCE`) and are not qualified against llama.cpp.
- The control-subset overloads of `encode`, `count`, `encodeUtf8` and `countUtf8` recognize only the listed control spellings, longest first, with `parseSpecial` on. Other control spellings stay ordinary text. Listing every control gives the usual result; an unknown spelling is refused. They work with byte-level BPE tokenizers, including loaded files, and refuse SentencePiece, WordPiece and Unigram definitions. Sessions, batches, chunking and streams keep all-or-none parsing.

## BERT model inputs (experimental)

For an experimental `tokenizer.json` WordPiece file with the BERT template, such as all-MiniLM-L6-v2's, `modelInputs()` prepares the fixed-width arrays a BERT encoder takes. Encoding is unchanged; the content of each sequence is the unframed `encode`. Settings declared in the file are never applied: pass the length, overflow policy and special-token parsing explicitly.

```java
Tokenizer tokenizer = Tokenizer.loadExperimental(Path.of("tokenizer.json"), pinnedId);
ModelInputs inputs = tokenizer.modelInputs();
var options = ModelInputOptions.truncating(128).withParseSpecial(true);   // Hugging Face's default parsing

ModelInput one = inputs.single("A man is eating food.", options);       // [CLS] A [SEP], padded to 128
ModelInput two = inputs.pair("A man is eating food.", "Someone eats.", options);
ModelInputBatch batch = inputs.pairs(List.of("q1", "q2"), List.of("d1", "d2"), options);
int[] ids = batch.inputIds(), mask = batch.attentionMask(), types = batch.tokenTypeIds();  // row-major
```

`ModelInputOptions.refusing(n)` fails with `LIMIT_EXCEEDED` instead of truncating. A batch fails as a whole with `ModelInputBatch.Failure`, naming the earliest failing row.

A batch call checks the list sizes before it reads any row, so an oversized list is refused without being copied. It then encodes each row twice, once to check it and once to fill the arrays. Besides the result it holds one reference per row and one row's pieces at a time. A single very long text still needs memory in proportion to its length; nothing cuts it to fit a memory budget.

[`examples/ModelInputsExample.java`](../examples/ModelInputsExample.java) runs these calls: `java -cp burrtoken-2.2.0.jar examples/ModelInputsExample.java tokenizer.json` prints the definition ID to review, and adding the reviewed ID runs the example. See the [compatibility notes](roadmap/BurrToken-BG3-BG5-Model-Inputs.md) for the truncation rule, limits and what has been demonstrated.

## Upgrade and troubleshoot

| Symptom | Action |
| --- | --- |
| Coming from 2.1.0 | The 2.2.0 additions are new API only. An experimental Hugging Face WordPiece pin (`burr.hf-wordpiece.v1:…`) fails with `IDENTITY_MISMATCH`: review the `burr.hf-wordpiece.v3:…` identity and re-pin. Other identities are unchanged. To roll back, depend on 2.1.0 and restore the old pin. See the [2.2.0 release notes](roadmap/BurrToken-2.2.0.md#upgrade-and-rollback). |
| Coming from 2.0.0 | Nothing changes. The 2.1.0 additions are new API only. Then follow the 2.1.0 row. |
| Coming from 1.0.0 | Keep the Java package. Recompile and handle `TokenizerFailure.Unit.UTF8_INDEX` in exhaustive switches. Earlier Burr clients should follow the [migration notes](../README.md#install). |
| Ambiguous directory or unsupported file | Supply the exact file and check the [coverage matrix](roadmap/BurrToken-2.0.0.md#tokenizer-coverage-audit). Standalone SentencePiece model files and arbitrary normalization pipelines are outside scope. |
| Experimental vocabulary | Use `Tokenizer.loadExperimental(path, trustedId)` only after confirming the documented layout. Gemma, Mistral, WordPiece and Unigram coverage varies by revision. |
| Malformed input | Inspect the exception through `TokenizerFailure` when available. Use its unit and position. Byte failures count from the slice start. |
| Missing byte in a vocabulary | Keep strict mode for evidence. Explicit skipping drops input. A lossless alternative requires a compatible vocabulary and model. |
| Count differs from a service | Check definition, template revision, BOS, special parsing, normalization and hidden server overhead before changing the reserve. |

See the [detailed API recipes and verification notes](roadmap/BurrToken-2.0.0.md) for loader constraints, session ownership and additional examples.
