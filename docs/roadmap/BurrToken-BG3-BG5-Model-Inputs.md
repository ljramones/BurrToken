# BurrToken BG3–BG5: BERT model inputs

**29 December 2026 · local branch `feature/bg3-bg5-model-inputs`, version 2.2.0-SNAPSHOT, not released.** BG3–BG5 add optional model-input preparation to [T5-WP](BurrToken-Roadmap.md#t5-wp--minilm-wordpiece-proposed-planning-target-220): WP4 for single sentences, plus sentence pairs and rectangular batches, which BG0 listed as follow-ups. Like the JSON WordPiece route it serves, the feature is experimental. Nothing here is a release or a consumer migration.

**BG6 update, 29 December 2026.** These notes are part of the 2.2.0 release candidate. BG6 bounded the memory a batch call uses ([batches](#rules)) and ran the Transformers cross-check; see the [2.2.0 release notes](BurrToken-2.2.0.md). The qualification below is BG5's, on its own bytes.

## What is new

`Tokenizer.modelInputs()` returns a `ModelInputs` for an experimental `tokenizer.json` WordPiece definition whose `post_processor` is the validated BERT template. Every other tokenizer refuses with `UNSUPPORTED_RULE`.

| Call | Result |
| --- | --- |
| `single(text, options)` | `[CLS] A [SEP]`, padded on the right |
| `pair(first, second, options)` | `[CLS] A [SEP] B [SEP]`: type 0 through the first `[SEP]`, type 1 after it. Needs the file's pair template, otherwise `UNSUPPORTED_RULE` naming `post_processor.pair` |
| `singles(texts, options)`, `pairs(first, second, options)` | A `ModelInputBatch`: fixed width, rows in order, row-major arrays. Each row equals its individual call |

`ModelInputOptions` holds the width (`length`, 1 to 1,048,576), the overflow policy and `parseSpecial`.
- The overflow policy is `TRUNCATE_LONGEST_FIRST` or `REFUSE`.
- `ModelInputOptions.truncating(128)` and `refusing(128)` leave control spellings as text.
- `withParseSpecial(true)` treats `[CLS]`, `[SEP]`, `[PAD]`, `[MASK]` and `[UNK]` in the text as controls. That matches Hugging Face's default.

Each result offers:
- `inputIds()`, `attentionMask()` and `tokenTypeIds()`;
- `length()`, the positions before padding, template included;
- `truncated()`, true when content pieces were removed.

Arrays are fresh copies owned by the caller. Results and `ModelInputs` are immutable and thread-safe.

```java
Tokenizer tokenizer = Tokenizer.loadExperimental(Path.of("tokenizer.json"), pinnedId);
ModelInputs inputs = tokenizer.modelInputs();
var options = ModelInputOptions.truncating(128).withParseSpecial(true);

ModelInput one = inputs.single("A man is eating food.", options);
ModelInput two = inputs.pair("A man is eating food.", "Someone eats.", options);
ModelInputBatch batch = inputs.singles(List.of("first", "second", "third"), options);
int[] ids = batch.inputIds();          // 3 * 128 values, row-major
int[] mask = batch.attentionMask();
boolean cut = batch.truncated(2);
```

## Rules

**Content.**
- Each sequence's content is exactly `encode(text, new EncodeOptions(false, parseSpecial))`.
- `encode`, `count`, `EncodeOptions.RAW` and every identity are unchanged. RAW still adds `[CLS]` only.
- Declared `truncation` and `padding` remain provenance only and are never applied.

**Template and padding.**
- A single sentence needs at least 2 positions, and a pair at least 3. A shorter length is refused with `INCOMPATIBLE_OPTIONS`. Hugging Face instead wraps around and returns the untruncated sequence, longer than requested.
- At length 128 a single sentence keeps at most 126 pieces. 128 is a configuration of the caller, not a limit of the library or of the model.
- Padding is `[PAD]` with type 0 and mask 0.
- The mask is 1 at every position produced by the text or the template. That includes a literal `[PAD]` parsed from the text, which has ID 0 and is attended.

**Truncation** is right-side and counts pieces, not words. For a pair with `n` content positions it follows Hugging Face's `longest_first` formula:
1. A pair that fits is kept whole.
2. Otherwise, a shorter sequence that uses at most half of `n` is kept whole, and the longer one is cut to the rest.
3. Otherwise each sequence keeps `⌊n/2⌋` pieces, and the odd position goes to the longer sequence. When the two are the same length, it goes to the second.

`REFUSE` fails with `LIMIT_EXCEEDED` instead of cutting.

**Absent and empty B.** An empty second sequence is not an absent one. `pair(a, "")` gives `[CLS] A [SEP] [SEP]`, with type 1 on the last `[SEP]`.

**Batches.**
1. Sizes are checked first, before any row is read or copied: pair lists must have the same size, and `rows × length` may not exceed 16,777,216 positions.
2. Every row is encoded and checked, in order. Nothing is kept.
3. Only then are the result arrays allocated, and each row is encoded again to fill them.

**Batch memory (BG6).** Besides the result (three `int` arrays of `rows × length`, plus a length and a flag per row), a call holds one reference per row for each list and the pieces of one row, or one pair, at a time. A list that changes size during the call fails with `ConcurrentModificationException`. A single text's pieces still need memory in proportion to its length: there is no text-length limit, and content is never cut to fit a memory budget. In BG5, a call kept every row's untruncated pieces until the end.

The first failing row fails the whole call with `ModelInputBatch.Failure`, which carries the row and the underlying code. No partial result is returned. An empty list gives an empty batch.

**Failures.**

| Input | Failure |
| --- | --- |
| Null text, list, row or options | `NullPointerException` naming it |
| Pair lists of different sizes | `INCOMPATIBLE_OPTIONS`, before any row is read |
| Malformed UTF-16 | `MALFORMED_INPUT`, as for `encode` |

The validated template kind (none, single only, or single and pair) is kept in the definition but outside the identity. It is validated to be exactly BERT's, so it decides only whether model inputs are available, never an ID. A file without a `post_processor` gets no model inputs, because the reference adds nothing to such a file either.

## Demonstrated, not general

The evidence covers one profile:
- `sentence-transformers/all-MiniLM-L6-v2` at revision `1110a243…`, with the unchanged `tokenizer.json` (SHA-256 `be50c362…`) and its derived copy;
- small synthetic fixtures;
- the oracle Hugging Face tokenizers 0.23.3. Transformers 5.27.1, which uses the same tokenizers backend, was run as a cross-check in BG6, not in BG5.

It does not show support for:
- other BERT vocabularies, cased models, other normalizer settings or other templates. Those are refused, or untested if they load;
- left padding or truncation, strides, overflowing windows, `only_first` or `only_second`;
- dynamic or multiple-of padding, or batches mixing singles and pairs;
- offsets, tensors, dtypes or model execution.

## Versioned capability matrix (2.2.0)

| Definition and route | Encode IDs | Model inputs | Status | Evidence | First unsupported step |
| --- | --- | --- | --- | --- | --- |
| MiniLM `tokenizer.json`, experimental WordPiece | Exact parity (`burr.hf-wordpiece.v3`) | Single, pair and batch: exact parity | Experimental opt-in | BG2 and BG3–BG5 review packages | Offsets; decoding against Hugging Face |
| Other `tokenizer.json` WordPiece passing validation | As MiniLM's route; not qualified per vocabulary | Available if the BERT template is declared; not qualified | Experimental, implementation-only | Synthetic fixtures | Per-model qualification |
| GGUF WordPiece (mxbai, nomic) | llama.cpp b13368 parity (`burr.bert-wordpiece.v1`) | Refused (`UNSUPPORTED_RULE`) | Experimental opt-in, unchanged | GGUF replays | No validated template in GGUF |
| Byte-level BPE, SentencePiece, Unigram, Gemma | Unchanged from 2.1.0 | Refused | Unchanged | 2.1.0 record, regression replays | Not BERT |

Rows 1 and 2 are new in 2.2.0; 2.1.0 refused the publisher's MiniLM file and had no model inputs.

## Migration

Nothing changes for existing callers. Pins, IDs, counts and refusals are identical to BG2's, and the new types are additive. To prepare inputs that EX-2's model expects, pass `truncating(128).withParseSpecial(true)`. EX-2 keeps its local tokenizer until a separately authorized substitution passes its own gates.

## Qualification (final source `3afdcd4`, JAR SHA-256 `0515d6c7…`)

**Setup.**
- Reference: Hugging Face tokenizers 0.23.3, run offline and serially on the unchanged MiniLM file. Its declared settings were discarded, and explicit `longest_first` truncation and right padding were applied.
- Case selection, seeds and the tie rule were frozen before any Java was written.
- Held-out pairs and batches were compared once, in BG5.
- The Transformers 5.27.1 cross-check was not run: its only offline copy was removed by another project's cleanup before BG5. Nothing was substituted or installed.

| Check | Result |
| --- | --- |
| All 3,209 frozen inputs at 128, as single sentences | 12,836/12,836 lines, both files: P and L, truncating and refusing |
| BG0 edge cases, boundary lengths (125–127 pieces at 128; L−3…L+1 for 14 lengths), special tokens | 1,424/1,424 |
| Shapes below the frame | 20/20 refused, by design. The reference returns untruncated output there |
| Pairs: 1,137 development and 640 held-out (mixed scripts), every pair also swapped | 7,108/7,108 lines. Includes 67 equal-length ties in P and 61 in L (41 and 39 with an odd budget), empty firsts and seconds, exact fits, one-over and lengths 3–5 |
| Batches: 62 batches of singles and pairs, sizes 0, 1, 2, 7, 32 and 39, uneven and duplicate rows | 1,416/1,416 lines. Every row equals its individual call |
| Totals per file | 22,804/22,804 on the publisher's file and 22,804/22,804 on the derived file |
| Unit tests | 192 (179 existing + 13 new) |
| BG2's accepted suite on the final bytes | 13/13 gates. Unframed IDs 3,209/3,209 and 43,345/43,345, scan 2,224,128/2,224,128, pin and provenance 28/28; negative controls 13/13 |
| 18 GGUF and native replays; 9 JSON profiles | All pass. Logs identical to BG2's apart from paths |
| Scalar, vector, repeat JVM, `en-US`, `tr-TR` | Byte-identical outputs |
| External Java consumer, no Python, network denied | 8,250/8,250 results. Both documented examples compile with `-Werror` and run |
| Two clean offline builds | Byte-identical JARs, revision `3afdcd4`, 2.2.0-SNAPSHOT |
