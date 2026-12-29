# BurrToken BG1: MiniLM publisher files and WordPiece cleaning

**28 December 2026 · local branch `feature/bg1-wordpiece-wp1-wp2`, not released.** BG1 implements [T5-WP](BurrToken-Roadmap.md#t5-wp--minilm-wordpiece-proposed-planning-target-220) milestones WP1 and WP2 on top of 2.1.0 (`255c62f`, recorded at `f1d6f2c`). The JSON WordPiece route stays experimental and behind `Tokenizer.loadExperimental`. Nothing here is a release, a version number or a consumer migration. WP3 (Unicode and specials), WP4 (model inputs) and WP5 (release qualification) are still open.

## What changed

| Area | 2.1.0 | BG1 |
| --- | --- | --- |
| Publisher `tokenizer.json` with declared `truncation` and `padding` | Refused with "Invalid or unsupported tokenizer.json" | Loaded by the experimental WordPiece route. The settings are validated and recorded, never applied |
| Declared settings on other JSON routes (BPE, Gemma, Unigram) | Refused, unnamed | Still refused, naming the key: `truncation: declared model-input settings are accepted only by experimental WordPiece` |
| Unknown top-level keys, `role_to_token`, `piece_normalizer` | Refused, unnamed | Still refused, naming the key |
| `post_processor.pair` of a WordPiece template | Accepted unchecked | Absent, or the BERT pair template (`[CLS] A:0 [SEP]:0 B:1 [SEP]:1`); anything else is refused |
| JSON WordPiece cleaning | Whitespace mapped first, so U+000B, U+000C and U+0085 split words | Controls deleted first, as Hugging Face's `BertNormalizer` does; only tab, LF and CR separate words |
| JSON WordPiece schema | `burr.hf-wordpiece.v1` | `burr.hf-wordpiece.v2` |
| GGUF WordPiece (`burr.bert-wordpiece.v1`, mxbai and nomic `916484dd…`) | llama.cpp b13368 order | Unchanged |

Every other refusal, identity, default and algorithm is unchanged. `EncodeOptions.RAW` still adds `[CLS]` as BOS and no `[SEP]`. Literal special tokens still need `parseSpecial`. No sidecar file is read.

## WP1 · Declared settings

A file's declared truncation and padding are the publisher's model-input preparation. BurrToken does not prepare model inputs, so it records them and leaves them unused. Raw `encode` and `count` return the same IDs whatever the file declares: no truncation, padding or framing. Caller options are the only options. Declared settings never replace or extend them.

The loader accepts these fields and refuses any other key, type or value with the key path and a reason:

| Field | Accepted |
| --- | --- |
| `truncation.max_length` | Integer 1–1,048,576 |
| `truncation.strategy` | `LongestFirst`, `OnlyFirst` or `OnlySecond` |
| `truncation.stride` | Integer from 0 to less than `max_length` |
| `truncation.direction` | Optional; `Right` or `Left` |
| `padding.strategy` | `"BatchLongest"` or `{"Fixed": n}` with n 1–1,048,576 |
| `padding.direction` | `Right` or `Left` |
| `padding.pad_to_multiple_of` | Optional; null or an integer 1–1,048,576 |
| `padding.pad_id`, `padding.pad_token` | The definition's `[PAD]` control, by ID and by name. They must agree |
| `padding.pad_type_id` | Integer 0–1,048,576 |

A section that is absent or null declares nothing. Refusal messages name keys from the file only when they are short ASCII identifiers. Any other key is shown as `<unprintable key>`, so file contents never reach a diagnostic.

### Three identities

`Tokenizer.provenance()` is new and experimental. For a definition read from a `tokenizer.json`, it returns three values. It is empty for GGUF files and for definitions built in code.

| Value | Covers | Changes when |
| --- | --- | --- |
| `fileSha256` | The exact file bytes | Any byte changes, including formatting |
| `declaredSettings`, `declaredSettingsSha256` | The canonical declared settings and the SHA-256 of their UTF-8 bytes | A declared setting changes |
| `definitionId()` | The effective encoding definition | Something that can change IDs changes |

The canonical form has no whitespace and lists keys in lexicographic order at every level:

```text
{"padding":{"direction":…,"pad_id":…,"pad_to_multiple_of":…,"pad_token":…,"pad_type_id":…,"strategy":…},"truncation":{"direction":…,"max_length":…,"stride":…,"strategy":…}}
```

An omitted truncation direction is written as `"Right"`, an omitted `pad_to_multiple_of` as `null`, and an absent section as `null`. A file that declares nothing records `{"padding":null,"truncation":null}`.

The publisher's MiniLM file and EX-2's derived copy (`truncation` and `padding` set to null, re-serialized) therefore have one definition ID and the same IDs, but different file and settings digests.

## WP2 · Cleaning order

Hugging Face's `BertNormalizer` with `clean_text` first deletes U+0000, U+FFFD and the control, format and private-use characters, except tab, LF and CR. Only then does it map whitespace to spaces. 2.1.0's JSON route followed llama.cpp and tested whitespace first. As a result, U+000B, U+000C and U+0085, which are controls that llama.cpp counts as whitespace, split a word instead of disappearing. For MiniLM, `ab`, then one of those characters, then `cd` encodes as `[5925, 2094]` in the publisher's library. 2.1.0 gave `[11113, 3729]`.

BG1 deletes before mapping, on the JSON route only. The GGUF route keeps llama.cpp's order, which its references require. The character tables, special handling and every other category decision are unchanged.

### Migration from `burr.hf-wordpiece.v1`

- IDs change only for text in which U+000B, U+000C or U+0085 stands between characters that are not separators. Everything else is unchanged.
- Every JSON WordPiece identity moves from `burr.hf-wordpiece.v1:…` to `burr.hf-wordpiece.v2:…`. A v1 pin is refused with `IDENTITY_MISMATCH`, so a stored pin or a cache keyed by definition ID cannot silently accept the new behaviour.
- There is no v1 compatibility mode. Code that needs v1 IDs keeps the 2.1.0 JAR.
- Re-pin after reviewing the new identity. For all-MiniLM-L6-v2 at revision `1110a243…`, 2.1.0 gave `burr.hf-wordpiece.v1:f6cd65f3…` for the derived copy only. BG1 gives `burr.hf-wordpiece.v2:5983d3d61c4e1a3c3955b5b72030a8aba6739ad512a6e57386bfaf1c120718b9` for both files.

## Still open

- **U+2E52 (WP3).** The publisher treats `ab⹒cd` as one unknown word, `[100]`. BurrToken treats U+2E52 as punctuation and gives `[11113, 100, 3729]`. The code has no exception for this character and the comparison was not relaxed. The 152 code-point probes and BG0's hypotheses H1–H4 are kept for WP3.
- **Model inputs (WP4).** There is still no framing, attention mask, type IDs, padding or truncation. `RAW` is half-framed for BERT. Use `new EncodeOptions(false, true)` for unframed pieces.
- **EX-2** keeps its local tokenizer. Substitution needs WP3's disposition, WP4 and a separately authorized replacement that passes EX-2's own criteria.

## Verification, 28 December 2026

The candidate is source `9ee3301` (tree `94bddefe`). Two clean offline builds from fresh clones produced the same JAR, SHA-256 `8cd011770ed3973c006f20f9476410de8e942402e30939cc1229a8d46fa0edbe`, and each passed 174 tests. The POM version is still 2.1.0, so the manifest says 2.1.0 too. The JAR records the source revision, and its digest is what identifies it. It is not a release.

**EX-2's frozen corpus.** A fresh Java 25 consumer, compiled against the packaged JAR only, encoded all 3,209 inputs. It ran in scalar and vector JVMs, and the two outputs were byte-identical. The independent reference is Hugging Face `tokenizers` 0.23.3 with Transformers 5.27.1 on the publisher's files only, with no truncation, padding or specials added. Its two call paths agree on every input. The inventory, the oracle digests and the pass rules were frozen from the 2.1.0 run before the candidate was compared.

| Set | Inputs | 2.1.0, derived copy | BG1, publisher file | BG1, derived copy |
| --- | ---: | ---: | ---: | ---: |
| Cases | 46 | 45 | 46 | 46 |
| Fuzz | 3,000 | 2,596 | 3,000 | 3,000 |
| Code-point probes | 152 | 148 | 151 | 151 |
| Literal specials | 11 | 11 | 11 | 11 |
| **Total** | **3,209** | **2,800** | **3,208** | **3,208** |

- **Options.** The table uses `new EncodeOptions(false, true)`. With `new EncodeOptions(false, false)`, compared against the reference with `split_special_tokens=True`, the results are again 3,208 for both files. `RAW` gives `[CLS]` followed by those IDs for every input.
- **Earlier results.** All 2,800 earlier matches are kept, and all 408 predicted control-character differences are corrected.
- **The one difference** is the U+2E52 probe above (`ab⹒cd`).
- **The released 2.1.0 JAR** refuses the publisher file. It does not meet these rules.
- **Negative controls.** Thirteen altered copies of the evidence each failed the runner for the expected reason:
  - a missing, duplicated or reordered row;
  - a changed ID of unchanged length, in either option arm;
  - a perfect score;
  - a wrong or legacy pin;
  - an altered input or oracle;
  - an omitted mismatch, a tampered baseline, or a refused load.

**Regressions.** The packaged candidate gave 0 ID and 0 decode mismatches on every replay, as did the released 2.1.0 JAR. Identities are unchanged except the JSON WordPiece identity, which is meant to change.

| Replay | Reference | Cases each |
| --- | --- | ---: |
| mxbai-embed-large and nomic-embed-text GGUF (`burr.bert-wordpiece.v1:916484dd…`) | llama.cpp b13368 | 7,000 |
| Invented Unigram fixture | llama.cpp b13368 | 7,000 |
| Gemma 3 1B GGUF (SentencePiece) | llama.cpp b13368 | 10,434 |
| 10 llama.cpp BPE vocabularies, real Llama 3.2, Qwen3 and gpt-oss files, and the pinned SmolLM2 fixture | llama.cpp b12977 | 4,000 |
| Synthetic JSON profiles: WordPiece, Unigram, ByteLevel, Qwen, Tekken, Gemma, NFD, NFKC, NFKD | `tokenizers` 0.23.3 | 500 |

Nothing was timed. The BG1 review package holds the per-case digests, the runner, the negative controls and the regression logs. The frozen inputs and the oracle's full ID lists stay private.
