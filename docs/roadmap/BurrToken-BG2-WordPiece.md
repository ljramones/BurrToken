# BurrToken BG2: WordPiece Unicode parity and special tokens

**28 December 2026 · local branch `feature/bg2-wordpiece-wp3`, version 2.2.0-SNAPSHOT, not released.** BG2 implements [T5-WP](BurrToken-Roadmap.md#t5-wp--minilm-wordpiece-proposed-planning-target-220) milestone WP3 on top of [BG1](BurrToken-BG1-WordPiece.md). The JSON WordPiece route stays experimental and behind `Tokenizer.loadExperimental`. Nothing here is a release or a consumer migration. WP4 (model inputs) and WP5 (release qualification) are still open.

## What changed

| Area | BG1 | BG2 |
| --- | --- | --- |
| JSON WordPiece normalization | One scalar at a time: the first scalar of its NFD, all marks deleted, llama.cpp b12977 classes, JDK lowercase | Hugging Face `BertNormalizer`'s order and data: clean, ideograph padding, NFD of the whole text with canonical ordering, deletion of Mn only, then lowercase |
| Hangul syllables | Leading consonant only | Full conjoining-jamo decomposition |
| Spacing (Mc) and enclosing (Me) marks, e.g. U+093F, U+20DD | Deleted | Kept, as in the reference |
| Multi-scalar decompositions, e.g. U+0BCA | Extra scalars dropped | Kept |
| Punctuation, controls, NFD and lowercase tables | llama.cpp and JDK (Unicode 16.0) | The reference's own, below. For example, U+2E52 is part of a word, not punctuation |
| U+2581 inside a JSON word | Could start a continuation and reach a word-start piece (`ab▁cd` gave `ab`, `cd`) | Never begins a continuation, so the word is `[UNK]`, as in the reference |
| JSON WordPiece schema | `burr.hf-wordpiece.v2` | `burr.hf-wordpiece.v3`; the identity covers the tables |
| Version | 2.1.0 | 2.2.0-SNAPSHOT (version-only commit `e5796bb`) |
| GGUF WordPiece, BPE, SentencePiece, Unigram, Gemma and all other routes | | Unchanged, with the same identities |

Special-token handling is unchanged: `[CLS]`, `[SEP]`, `[PAD]`, `[MASK]` and `[UNK]` are controls only with `parseSpecial`, and otherwise normalize as text. `EncodeOptions.RAW` still adds `[CLS]` as BOS and no `[SEP]`. Declared truncation and padding are still recorded and never applied. Malformed UTF-16 is still refused with `MALFORMED_INPUT` and the UTF-16 index.

## The reference's Unicode data

The reference is Hugging Face tokenizers 0.23.3. Its tables were identified by whole-table agreement over all 1,112,064 scalars, not from single characters:

| Use | Source | Unicode |
| --- | --- | --- |
| Controls deleted (Cc, Cf, Co), Mn deleted, punctuation (P* and ASCII punctuation) | Rust crate `unicode_categories` 0.1.1 | 8.0 contents |
| Canonical decomposition and combining classes | Rust crate `unicode-normalization-alignments` 0.1.12 | 9.0.0 |
| Lowercase | Rust `char::to_lowercase` in the 0.23.3 build | 17.0.0 (16.0 differs on 28 scalars) |
| Whitespace, ideographs | `White_Space`; tokenizers' fixed ranges | Unchanged since 6.3 |

`qualification/profiles/bert_tables.py` writes `BertTables.java`. It reads the two crate archives directly, rejects any whose SHA-256 differs from its crates.io checksum, takes lowercase from Python's `unicodedata` 17.0.0 (CPython 3.15), and checks every table before writing. Regeneration is byte-identical. The tables add 36 KB to the JAR. The route no longer depends on the JDK's Unicode version or default locale. A different reference version could change these tables and so the identity.

## Migration from `burr.hf-wordpiece.v2`

- Every JSON WordPiece identity moves to `burr.hf-wordpiece.v3:…`. A v1 or v2 pin fails with `IDENTITY_MISMATCH`, as does the old digest under the new schema.
- Re-pin after reviewing the new identity. For all-MiniLM-L6-v2 at revision `1110a243…`, both the unchanged and the derived file give `burr.hf-wordpiece.v3:c8b5ea7807f47995c06844b8d9cf0137b59e0afbf8216bc986eb714f204a8f45` (BG1: `…v2:5983d3d6…`).
- IDs change only for text the reference treats differently: Hangul, marks other than Mn, multi-scalar decompositions, and characters whose class differs between the old tables and the reference's.

## Qualification (candidate `221ccae`, JAR SHA-256 `e1a03b92…`)

| Check | Result |
| --- | --- |
| EX-2's frozen inputs, publisher and derived files | 3,209/3,209 in P and L; R is `[CLS]` + L; `count` equals the length |
| Full scan, every scalar alone and as `ab·cd`, MiniLM and a character vocabulary | 2,224,128/2,224,128 lines; 272/272 chunks byte-identical |
| Held-out 12,000, diagnostic 307, specials 90, canonical-ordering probes 30,948 | 43,345/43,345 per arm on both files; probes also on the character vocabulary |
| Malformed UTF-16 (8 inputs × 3 arms) | All refused for `encode` and `count` |
| Unit tests | 179 (174 existing + 5) |
| GGUF and native replays | 18/18, 0 ID and 0 decode mismatches, identities unchanged |
| Synthetic JSON profiles | 9/9; only the WordPiece identity changed |
| Scalar and vector, repeat JVM, `en-US` and `tr-TR` | Byte-identical |
| Two clean builds | Identical JAR bytes |

U+2581 cannot be a JSON token, so it is absent from the character vocabulary. Its two character-vocabulary lines are a coverage gap, not a parity claim; it matches on MiniLM.
