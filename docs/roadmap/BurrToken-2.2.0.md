# BurrToken 2.2.0 release notes

**29 December 2026 · release candidate, not published.** Version 2.2.0 completes [T5-WP](BurrToken-Roadmap.md#t5-wp--minilm-wordpiece-proposed-planning-target-220). It adds two experimental features, demonstrated only for `sentence-transformers/all-MiniLM-L6-v2`: loading the publisher's Hugging Face WordPiece `tokenizer.json` with the reference's normalization, and fixed-width BERT model inputs. The [qualification record](../../qualification/releases/2.2.0/README.md) is kept apart from the source and lists the release assets and their checksums.

## Changes since 2.1.0

| Area | 2.1.0 | 2.2.0 | Details |
| --- | --- | --- | --- |
| Publisher `tokenizer.json` that declares `truncation` and `padding` | Refused | Loaded by the experimental WordPiece route. Settings are validated, recorded in `Tokenizer.provenance()` and never applied | [BG1](BurrToken-BG1-WordPiece.md) |
| JSON WordPiece normalization | One scalar at a time, llama.cpp classes, JDK lowercase | Hugging Face `BertNormalizer` and `BertPreTokenizer` order with the reference's own Unicode tables | [BG2](BurrToken-BG2-WordPiece.md) |
| JSON WordPiece identity | `burr.hf-wordpiece.v1` | `burr.hf-wordpiece.v3` (v2 existed only on an unreleased branch) | [Upgrade](#upgrade-and-rollback) |
| BERT model inputs | None | `Tokenizer.modelInputs()`: single sentences, pairs and rectangular batches, truncating longest-first or refusing | [BG3–BG5](BurrToken-BG3-BG5-Model-Inputs.md) |
| Batch memory | — | Sizes are checked before any row is read; one row's pieces are held at a time | [Batch memory](BurrToken-BG3-BG5-Model-Inputs.md#rules) |
| GGUF WordPiece, byte-level BPE, SentencePiece, Unigram, Gemma | | Unchanged: identities, IDs, counts and refusals | Regression replays in the record |

Defaults are unchanged. `EncodeOptions.RAW` still adds `[CLS]` as BOS and no `[SEP]`. Literal special tokens are controls only with `parseSpecial`. Model inputs are available only with the validated BERT template. A length below the frame (2 for a single, 3 for a pair) is refused with `INCOMPATIBLE_OPTIONS`.

## Public API

The change is additive; no public type, method or field was removed or changed.

- New types: `ModelInputs`, `ModelInput`, `ModelInputBatch` with `ModelInputBatch.Failure`, `ModelInputOptions` with `ModelInputOptions.Overflow`, and `Tokenizer.Provenance`.
- New methods: `Tokenizer.modelInputs()` and `Tokenizer.provenance()`.

A new example, [`examples/ModelInputsExample.java`](../../examples/ModelInputsExample.java), prints a file's definition ID for review and then prepares a single, a pair, a batch and a refused batch.

## Upgrade and rollback

1. Code compiled against 2.1.0 runs unchanged. Recompiling needs no source changes.
2. A stored `burr.hf-wordpiece.v1:…` pin, from 2.1.0's experimental route, fails with `IDENTITY_MISMATCH`, so a cache keyed by definition ID cannot silently take the new behaviour. Load once without a pin, review the new identity and re-pin. For all-MiniLM-L6-v2 at revision `1110a243…`, both the publisher's file and the derived copy give `burr.hf-wordpiece.v3:c8b5ea7807f47995c06844b8d9cf0137b59e0afbf8216bc986eb714f204a8f45`. 2.1.0 refused the publisher's file and gave `burr.hf-wordpiece.v1:f6cd65f3…` for the derived copy.
3. GGUF WordPiece keeps `burr.bert-wordpiece.v1:916484dd…` for mxbai-embed-large and nomic-embed-text. Every other identity is unchanged.
4. To roll back, depend on 2.1.0 again, restore the v1 pin, and remove calls to `modelInputs()` and `provenance()`.

## Scope

Experimental means opt-in through `Tokenizer.loadExperimental(path, trustedId)`. The demonstrated profile is pinned to all-MiniLM-L6-v2 at revision `1110a243fdf4706b3f48f1d95db1a4f5529b4d41` (`tokenizer.json` SHA-256 `be50c362…`) and its derived copy. Other BERT vocabularies that pass validation load but are not qualified. Cased models, other normalizer settings or templates, left padding or truncation, strides, offsets and tensors are refused or untested. See the [capability matrix](BurrToken-BG3-BG5-Model-Inputs.md#versioned-capability-matrix-220).

## Reference and Unicode versions

- **Oracle.** Hugging Face tokenizers 0.23.3, the official PyPI wheel `tokenizers-0.23.3-cp310-abi3-macosx_11_0_arm64.whl`, run offline and serially on the unchanged file. Declared settings were discarded and explicit `longest_first` truncation and right padding applied.
- **Cross-check.** Transformers 5.27.1, used through `PreTrainedTokenizerFast` and `AutoTokenizer` on local files only. It calls the same tokenizers 0.23.3 backend, so it checks the call path, not the algorithm independently. Transformers treats an empty second text (`text_pair=""`) as no pair and returns `[CLS] A [SEP]`. BurrToken and tokenizers keep the empty pair, `[CLS] A [SEP] [SEP]`.
- **Unicode tables.** These are the tables the reference uses, identified by whole-table agreement over all 1,112,064 scalars:

  | Data | Source | Unicode version |
  | --- | --- | --- |
  | Controls, nonspacing marks, punctuation | Crate `unicode_categories` 0.1.1 | 8.0 contents |
  | Decomposition and combining classes | Crate `unicode-normalization-alignments` 0.1.12 | 9.0.0 |
  | Lowercase | The 0.23.3 build's `char::to_lowercase` | 17.0.0 |

  The route no longer depends on the JDK's Unicode version or default locale. A different reference version could change these tables, and so the identity.

## U+2581, malformed UTF-16 and held-out evidence

- **U+2581.** It cannot be a JSON token, so the synthetic character vocabulary has none. Its two lines in the character-vocabulary scan are a coverage gap, not a parity claim. On MiniLM it matches the reference: inside a word it never begins a continuation, so the word becomes `[UNK]`.
- **Malformed UTF-16.** A Java string with an unpaired surrogate is refused with `MALFORMED_INPUT` and its UTF-16 index, by `encode`, `count` and every model-input call. A batch reports the failing row. The reference cannot receive such a string, so this is BurrToken's policy, not a parity claim. The Unicode scans cover the 1,112,064 scalars, which exclude surrogates.
- **Held-out reuse.**
  - EX-2's 3,209 frozen inputs were development data from BG0 onwards.
  - BG2's 12,000 held-out texts were compared once in BG2. BG5's 640 held-out pairs and its held-out batches were compared once in BG5.
  - Later runs of these sets are regression evidence only.
  - BG6 added a fresh set (seed `2026122906`) of texts found in no earlier input. It was frozen with its reference outputs before any candidate ran. It is the only previously unseen evidence for 2.2.0.

## Generated tables, notices and redistribution

`BertTables.java` is generated by `qualification/profiles/bert_tables.py`. The script reads the two crate archives directly, rejects any whose SHA-256 differs from its crates.io checksum, and takes lowercase from Python's `unicodedata` 17.0.0. Regeneration is byte-identical. The generated file contains data only, no code from the crates.

Both crates are dual-licensed `MIT OR Apache-2.0`. `META-INF/NOTICE` attributes them under Apache-2.0, and `META-INF/licenses/Unicode.txt` carries the Unicode License V3. No model, vocabulary or tokenizer file is redistributed: tests use invented fixtures and record only digests of the MiniLM files.

**Open for the owner (not legal advice):**
- Confirm the Apache-2.0 election and the NOTICE wording for the crate-derived tables.
- Confirm that the Unicode License V3 notice covers redistribution in the runtime JAR and the Maven archive.
- Decide whether naming all-MiniLM-L6-v2 and its digest in public notes needs any further attribution.

## Known limits

- **Batch memory.** A model-input batch needs the result arrays (`rows × length` positions, at most 16,777,216), one reference per row for each list, and one row's pieces at a time. A single very long text needs memory in proportion to its length: there is no text-length limit, and content is never cut to fit a memory budget.
- **Performance.** No performance claim is made for 2.2.0.
