# BurrToken BG0 WordPiece and coverage audit

**28 December 2026 · BG0 with Addendum 1 · static review and documentation only.** Base `f1d6f2c`, the BurrToken 2.1.0 record commit (release source `255c62f`). No project or model code was built, tested or run. The [roadmap](BurrToken-Roadmap.md#t5-wp--minilm-wordpiece-proposed-planning-target-220) carries the resulting milestone. "2.2.0" is a planning target, not a release commitment.

Each claim has one evidence class.

| Class | Meaning |
| --- | --- |
| Observed | Measured by DynamisNPU EX-2 on 28 December, cited by record digest in [section 6](#6-evidence-digests) |
| Source | Read in this repository at `f1d6f2c`, cited by path and line |
| Receipt | A versioned release or qualification record |
| Hypothesis | Inferred from source or reference documentation, not measured |
| Future test | Evidence that does not exist yet |

## 1. What exists (BG0.1)

### Baseline and divergence

| Item | Finding | Class |
| --- | --- | --- |
| Current release | BurrToken 2.1.0, `org.dynamisengine:burrtoken:2.1.0`, package `org.dynamisengine.burrtoken`. Source `255c62f6`, record `f1d6f2c`. GitHub release v2.1.0, published 24 December 01:30 UTC. JAR SHA-256 `5ddd117a49295a028c651445a9ff7f93c856f1f4b963e1b130cf55ed3cc50697`, whose manifest names source `255c62f`. | Receipt: [2.1.0 record](../../qualification/releases/2.1.0/README.md). Observed: EX-2's capture of the GitHub release and its downloaded JAR. |
| Development tree | No local branch or tag contains a commit after `f1d6f2c`. Local `main` and `origin/main` are `cb3c586`, the 2.0.0 record. Before this documentation branch, no local branch or tag reached `255c62f` or `f1d6f2c`, and there is no local `v2.1.0` tag. The upstream tip was not fetched and is unknown. | Source (git) |
| 2.0.0 lead | Tag `v2.0.0` is `5f89191fe3cada30c327599b179fd2a2f04aced7`, the 2.0.0 release source. `cb3c586` records its qualification. Both are ancestors of `255c62f`. | Source (git), [2.0.0 record](../../qualification/releases/2.0.0/README.md) |
| What EX-2 inspected | The published 2.1.0 JAR, same digest, through `Tokenizer.loadExperimental(path)` and `encode(text, new EncodeOptions(false, parseSpecial))`. EX-2 first relied on a 16 December research-branch README describing Burr 0.1.0, with no WordPiece. | Observed; Source |
| Public WordPiece entry points | `Tokenizer.loadExperimental(path[, pin])` for `tokenizer.json` (Tokenizer.java:70-77); `ModelCatalog.experimentalEmbeddingModels()` for the mxbai and nomic GGUF definition (ModelCatalog.java:109-113); `TokenizerDefinition.experimentalWordPiece(...)` for application-built vocabularies ([2.0.0 notes](BurrToken-2.0.0.md#uncased-bert-wordpiece)). | Source |
| Coordinates | Burr 0.1.0 is `org.dynamisengine:burr`. BurrToken 0.2.0 renamed the artifact but kept the `org.dynamisengine.burr` package. From 1.0.0 the package is `org.dynamisengine.burrtoken` (AGENTS.md:17). BurrToken has no consumer-specific WordPiece loader. | Source |

Stale statements, flagged here rather than rewritten:

- AGENTS.md:17 calls 1.1.0 the current release.
- README.md:139 links release evidence only up to 1.1.0, and README.md:145 lists only GGUF families. Neither mentions experimental WordPiece.
- The [roadmap](BurrToken-Roadmap.md) stage table is dated 18 December. Its release table stops at a planned 1.x row, and T5 still says "0.5.0 adds a separate SentencePiece encoder", although 2.0.0 shipped experimental SentencePiece GGUF pins.
- Roadmap T4 says NNJava does not use BurrToken. The 2.1.0 record says BurrToken replaced NNJava's byte-level BPE encoder (qualification/releases/2.1.0/README.md:12,24). Both statements are partly right; see [consumer needs](#consumer-needs).

### Coverage ledger reconciliation

The 23 December Astra ledger has 47 cases (SHA-256 `37c85bfc362df8d3…`). Its counts match the commission.

| Ledger status | Cases | Notes |
| --- | ---: | --- |
| Reviewed ordinary release | 7 | Default GGUF |
| Reviewed experimental release | 8 | Experimental GGUF pins |
| Historical | 21 | Earlier development evidence |
| Implementation-only | 7 | Code and tests, no release evidence |
| Unsupported | 3 | Standalone SentencePiece model (M44), unknown pipeline (M45), real Command-R (M47) |
| Unknown | 1 | Real Phi-3 or T5 revision (M46) |
| **Total** | **47** | |

All 18 JSON cases (8 default, 10 experimental) are historical or implementation-only. M21 (mxbai) and M22 (nomic) share definition `916484dd…`. M35 is the invented 14-word `bert.json`. These are cases, not algorithms.

Changes since 23 December:

- 2.1.0 adds `customBpe` and control subsets. Its NNJava replay (4,132 inputs, 303,593 IDs) qualifies one SmolLM2-family custom definition on the reference path. It adds no WordPiece evidence.
- EX-2 adds the first real-publisher WordPiece JSON evidence. It is external, it was measured on a derived file, and it changes no ledger status.
- A pinned MiniLM case would be a new ledger row once WP5 runs. M35 stays implementation-only.

### MiniLM from file to model inputs

| Step | 2.1.0 behaviour | Evidence | Class |
| --- | --- | --- | --- |
| 1 Discover | A directory with exactly one `tokenizer.json` or `*.gguf` resolves. Otherwise it is refused. | TokenizerFiles.java:28-41 | Source |
| 2 Opt in | `loadExperimental` goes to `TokenizerFiles.load`. A file without GGUF magic goes to `HuggingFaceDefinition.read`. | Tokenizer.java:70-72; TokenizerFiles.java:12-26 | Source |
| **3 Read: first blocker** | `truncation`, `padding`, `role_to_token` and `piece_normalizer` must be null. MiniLM declares truncation and padding. The error is "Invalid or unsupported tokenizer.json" and does not name the key. | HuggingFaceDefinition.java:26-27; TokenizerJson.java:34-35; TokenizerFilesTest.java:167; BurrToken-2.0.0.md:298 | Observed, Source |
| 4 Profile | With those keys null (derived file), `wordPiece()` accepts the pipeline. The single template is checked, the pair template ignored and neither applied. Result: `burr.hf-wordpiece.v1:f6cd65f3…`, reference encoder path. | HuggingFaceDefinition.java:206-242 | Observed, Source |
| 5 Specials | Literal `[CLS]` and similar spellings match only with `parseSpecial=true`. The reference matches them by default. `EncodeOptions.RAW` has `addBos=true`, which inserts `[CLS]` but never `[SEP]`. | SentencePieceEncoder.java:145-148,165; EncodeOptions.java:10 | Observed (3/11 by default), Source |
| 6 Normalize | The whitespace test (:133) runs before control deletion (:135), so U+000B, U+000C and U+0085 split words. Punctuation comes from the llama.cpp b12977 table, so U+2E52 splits. | SubwordSegmenter.java:122-147; CharacterTable.java:3 | Observed, Source |
| 7 Segment | Greedy longest match. A failed continuation turns the whole word into UNK. Words over 100 characters become UNK (JSON only). | SubwordSegmenter.java:162-188 | Source; no difference observed |
| 8 Frame | No template application, truncation, padding, attention mask or token-type IDs. `Prompt` can count an explicitly framed sequence. `TokenBatch` returns ragged arrays. | BurrToken-2.0.0.md:355-361; TokenBatch.java:63-107 | Source |
| 9 Model inputs | EX-2's own code frames, keeps 126 pieces, pads to 128 and builds masks and type IDs. EX-2 owns tensors and execution. | EX-2 report, gap 5 | Observed |

- **Earliest incompatibility:** step 3, HuggingFaceDefinition.java:26-27.
- **Earliest silent difference** once a derived file loads: step 6.
- **Earliest evidence gap:** no real BERT `tokenizer.json` is pinned or release-qualified (BurrToken-2.0.0.md:50,53,371).

Why earlier checks missed this:

- The JSON replay used Hugging Face `tokenizers` as its oracle (check-json.py:10,25). Its BERT alphabet (check-json.py:37-38) contains no controls, literal specials or rare Unicode.
- The GGUF WordPiece replay compared with llama.cpp b13368, which also tests whitespace first. Its corpus contains U+000B, U+000C and U+0085 (qualification/profiles/corpus.py:16), and both sides split there.

### Static hypotheses for WP3

None of these is measured. Each needs a future test against the pinned reference.

- **H1 Hangul.** SubwordSegmenter.java:127-130 keeps only the first code point of each scalar's NFD. A Hangul syllable decomposes into two or three conjoining jamo (category Lo). The reference's accent stripping removes only Mn, so it keeps every jamo. Expect different IDs for Hangul. EX-2's inputs contain no Hangul. The GGUF replay corpus does contain Hangul and matched llama.cpp, which suggests llama.cpp uses the same first-code-point rule.
- **H2 Spacing and enclosing marks.** SubwordSegmenter.java:135-136 deletes every code point in `CharacterTable.MARK`. That class is llama.cpp's mark flag, covering all M categories (character_table.py:7-12). The reference removes only Mn after NFD. Expect differences for Mc (for example U+093F) and Me.
- **H3 Other non-Mn decomposition tails.** H1's mechanism also affects precomposed characters whose decomposition continues with a non-Mn code point, such as U+0BCA.
- **H4 Mixed Unicode sources.** Classification uses llama.cpp b12977 tables. `Character.getType`, `toLowerCase` and `Normalizer` come from JDK 25 (Unicode 16). The reference uses its own tables. U+2E52 is one observed consequence; the full set is unknown.

## 2. EX-2 acceptance contract (BG0.2)

### Pinned definition

`sentence-transformers/all-MiniLM-L6-v2` at revision `1110a243fdf4706b3f48f1d95db1a4f5529b4d41`. Reference: Transformers 5.27.1 with `tokenizers` 0.23.3. Full digests are in [section 6](#6-evidence-digests).

`tokenizer.json` declares:

- `BertNormalizer` with clean_text, handle_chinese_chars and lowercase true, strip_accents null;
- `BertPreTokenizer`;
- WordPiece with `[UNK]`, `##` and a 100-character limit, 30,522 entries;
- `TemplateProcessing`: single `[CLS] A [SEP]`, pair `[CLS] A [SEP] B:1 [SEP]:1`;
- added tokens 0 `[PAD]`, 100 `[UNK]`, 101 `[CLS]`, 102 `[SEP]` and 103 `[MASK]`, all special and unnormalized.

The derived file differs only in `truncation` and `padding` being null. BG0 checked this by comparing the JSON.

### Declared settings and effective limits

| Source | Setting | Kind |
| --- | --- | --- |
| `tokenizer.json` truncation | max_length 128, LongestFirst, stride 0 | Declared |
| `tokenizer.json` padding | Fixed 128, Right, pad_id 0, pad_type_id 0, `[PAD]` | Declared |
| `tokenizer_config.json` | model_max_length 512, do_lower_case true | Declared |
| `sentence_bert_config.json` | max_seq_length 256, do_lower_case false | Declared |
| `config.json` | max_position_embeddings 512 | Model limit |
| EX-2 converted graph | Sequence length 128 | EX-2 test configuration |

The effective limit depends on the pipeline.

- Raw `tokenizers` applies the declared 128 truncation and padding when encoding. (Hypothesis)
- A Transformers tokenizer call applies its per-call options. EX-2's ID reference used no truncation, and its framed reference used `padding="max_length", max_length=128, truncation=True`. (Observed)
- Sentence-transformers truncates at 256 and pads per batch. (Hypothesis)

For EX-2, the effective sentence limit is 128 positions: 126 content pieces plus `[CLS]` and `[SEP]`. That is independent of the 512 position embeddings.

`do_lower_case false` in `sentence_bert_config.json` turns off only sentence-transformers' own extra lowercasing, while `BertNormalizer` still lowercases (hypothesis; the EX-2 IDs are consistent with it). BurrToken should not choose any of these limits itself. The caller supplies the length (WP1, WP4).

### Measurement boundaries

The vendor file was refused. Every BurrToken ID comparison used the derived file, with no automatic framing, no truncation and literal special parsing on. The two results stay separate.

| Frozen inputs | Total | BurrToken exact | EX-2 Java exact |
| --- | ---: | ---: | ---: |
| Cases | 46 | 45 | 46 |
| Seeded fuzz | 3,000 | 2,596 | 3,000 |
| Code-point probes | 152 | 148 | 151 |
| Literal specials | 11 | 11 | 11 |
| **Total** | **3,209** | **2,800** | **3,208** |

BG0 recounted every input from EX-2's stored dumps. The 409 differences split as follows:

- 404 fuzz inputs: 160 contain U+000B only, 162 U+0085 only and 82 both. No fuzz input contains U+000C.
- 1 case (`e12`), which contains U+000B and U+0085.
- 3 probes, with U+000B, U+000C and U+0085 each between letters. On their own, these characters match.
- 1 probe, U+2E52 between letters.

Of the 992 fuzz inputs containing U+000B or U+0085, 588 matched because the character sat next to an existing separator. With default `parseSpecial=false`, 3 of 11 special inputs match. A control-order fix predicts 3,208/3,209, but that is not measured. These deliberately chosen inputs do not estimate production error rates.

### Acceptance gates

These describe future tests. None is written now.

| Gate | Requirement | 2.1.0 state | Evidence for promotion |
| --- | --- | --- | --- |
| 1 Text cleaning | Reference order: delete U+0000, U+FFFD and control, format and private-use characters except tab, LF and CR. Then map White_Space to space, isolate CJK ideographs, apply NFD and remove Mn, and lowercase. Punctuation splits. Literal added tokens match before normalization. Pin the Unicode tables used for classification. | Wrong order for U+000B, U+000C and U+0085. U+2E52 differs. H1–H4 open. | EX-2's 152 probes plus new probes for H1–H4 and for code points assigned after Unicode 9, with the pinned table version stated |
| 2 WordPiece | Greedy longest match; `##`; IDs in vocabulary order; whole-word UNK after a partial match; over-100-scalar words become UNK; special IDs 0, 100, 101, 102 and 103 from the pinned file; refuse incompatible definitions by key | Matches on all EX-2 inputs, including a 101-character word. Diagnostics are generic. | Same corpus, plus negative definitions that must be refused by key |
| 3 Framed arrays | Unframed IDs and framed `[CLS] A [SEP]` compared separately. Length 128, keep at most 126 pieces, pad right with 0. Mask is 1 at content and template positions and 0 at padding positions. Type IDs are 0. Include single inputs and mixed-length batches. Pairs (`B` type 1) are future scope. Shape, dtype and provider binding stay with EX-2. | Absent | Framed reference dumps of IDs, masks and type IDs at 128 |
| 4 Reference cases | See the list below | Partly covered by EX-2 | A pinned case list with expected arrays |
| 5 Independent parity | Pinned `tokenizers` and Transformers on the unchanged file. EX-2 Java is a control, and BurrToken's own reader is not an oracle. Equal counts or similar embeddings cannot waive different IDs. EX-2's NumPy comparison only diagnoses downstream differences. | 2,800/3,209 on the derived file | 3,209/3,209, or a narrowly stated Unicode exception |
| 6 Ownership | EX-2 keeps tensor binding, execution, mask-aware pooling, normalization, 384-dimension comparison and similarity checks. Substitution comes later, with unchanged downstream criteria and no Python at Java runtime. | EX-2 uses its local tokenizer | A separately authorized substitution passing gates 1–5 and EX-2's existing embedding criteria |

Gate 4 reference cases, each compared as unframed IDs and as framed arrays:

- empty text, whitespace only, tab, LF and CR;
- contractions, punctuation runs and an unknown word after a partial match;
- precomposed and decomposed accents, Σ, ς, İ, ß and ligatures;
- CJK, Hangul (H1), Devanagari spacing marks (H2) and emoji;
- U+0000, U+FFFD, U+00AD, U+200B, U+FEFF, U+000B, U+000C and U+0085, each alone and inside a word;
- literal `[CLS]`, `[SEP]`, `[PAD]`, `[MASK]` and `[UNK]`, including PAD inside content (mask stays 1);
- unpaired surrogates and malformed UTF-8, which BurrToken refuses: record the refusal as a deliberate difference;
- words of 99, 100 and 101 scalars;
- content of 125, 126 and 127 pieces at length 128, and lengths just below, at and above 256 and 512 if those limits are ever used.

Offsets map normalized pieces back to the original text. Normalization deletes, decomposes and lowercases, so lossless reconstruction cannot be promised. BurrToken alignment refuses such spans (TokenAlignment.java:28-48). WordPiece offsets stay a follow-up. They are needed only if LiteraryNLP moves its tokenizer into BurrToken (see [consumer needs](#consumer-needs)).

### Inputs EX-2 still holds or must supply

- Framed-array reference dumps and their digests. The report states an exact framed match for EX-2 Java but cites no record.
- The sentence-transformers version, if its 256 limit ever matters.
- The EX-2 Java tokenizer source at `7bf480e9`, which BG0 did not inspect.
- Embedding results from EX-2's later model execution. These are separate evidence and BG0 did not inspect them.

## 3. Broader gaps (BG0.3)

The statuses are: exact ID parity, count-only, decoding, offsets, experimental opt-in, implementation-only, historical, unsupported, unknown and out-of-scope. A reader that accepts a file does not thereby qualify the file's full pipeline.

| Definition and route | Status | Evidence | First unsupported step | Consumers | Disposition |
| --- | --- | --- | --- | --- | --- |
| MiniLM vendor `tokenizer.json`, JSON | Unsupported | Observed; HuggingFaceDefinition.java:26-27 | Declared truncation and padding | EX-2 | WP1 |
| MiniLM derived `tokenizer.json`, JSON | Experimental opt-in, 2,800/3,209 exact | Observed | Control order, U+2E52, specials off by default | EX-2 | WP2, WP3, WP5 |
| Invented `bert.json`, JSON | Implementation-only | check-json.py:37-38 | None in its alphabet | None | Keep as unit evidence |
| mxbai and nomic GGUF WordPiece (one definition) | Experimental opt-in, exact ID parity and decoding vs llama.cpp b13368, not vs Hugging Face | ModelCatalog.java:109-113; BurrToken-2.0.0.md:371 | Hugging Face parity untested | None known | Regression baseline for WP2 |
| Cased BERT JSON (`lowercase` false) | Unsupported | HuggingFaceDefinition.java:211-213; TokenizerFilesTest.java:169 | Normalizer check | None known | Follow-up when requested |
| BERT JSON with `strip_accents` false, other special spellings or another word limit | Unsupported | HuggingFaceDefinition.java:213,217-219 | Profile check | None known | Follow-up when requested |
| BERT sentence pairs | Unsupported | Pair template ignored, :221-235 | No pair API | None required | Follow-up |
| Byte-level BPE GGUF: Llama 3.1/3.2, GPT-2, SmolLM2, Qwen2/3, gpt-oss | Exact ID parity (release) | 2.0.0 and 2.1.0 records | None | EI branch (legacy 0.1.0), LiteraryNLP, Tomoe; Barista through EI | Maintain |
| Byte-level BPE vendor JSON | Historical or implementation-only | Roadmap line 15: "Vendor JSON qualification remains open" | Release evidence | Unknown | Qualify on request |
| `customBpe` (2.1.0) | Exact ID parity for one NNJava SmolLM2 definition | 2.1.0 record, line 24 | Other custom definitions unqualified | NNJava integration branch | Maintain |
| Other byte-level GGUF (DeepSeek, Falcon, MPT, StarCoder and others) | Experimental opt-in, native checks | BurrToken-2.0.0.md:46-48 | Release evidence | None known | Hold |
| SentencePiece BPE GGUF (Gemma 3/4, Mistral, LLaVA) | Experimental opt-in, native checks | BurrToken-2.0.0.md:49 | Release evidence | Planned EI phases | Qualify on request |
| Gemma-style byte-fallback BPE JSON | Implementation-only | BurrToken-2.0.0.md:294 | Vendor file evidence | None known | Hold |
| Unigram (T5-style) | Implementation-only, invented fixture | BurrToken-2.0.0.md:363-367 | Real checkpoint, precompiled charsmap, byte fallback | None known | Research |
| Standalone SentencePiece `.model` | Unsupported | User-Guide.md:102; ledger M44 | Format | None known | Exclude until requested |
| Command-R real file; Phi-3 or T5 revision | Unsupported; unknown | Ledger M47, M46 | Byte alphabet; no pinned revision | None known | Hold |
| tiktoken rank files, WordLevel | Out-of-scope | No loader in `src/main` | Format | None known | Exclude until a consumer asks |
| Sidecars (`tokenizer_config.json`, `special_tokens_map.json`, `sentence_bert_config.json`), bare `vocab.txt` | Unsupported by design | BurrToken-2.0.0.md:280,350 | Not read | EX-2 reads its own | Keep. The caller supplies limits. |

Features across definitions:

| Feature | Status | Evidence |
| --- | --- | --- |
| Count | Equals encode length on every route | Tokenizer.java:295 |
| Ordered batches | Supported, ragged `int[][]`, no masks | TokenBatch.java:63-107 |
| Rectangular batches, masks, type IDs, padding, truncation | Absent | EX-2 report, gap 5 |
| Overflow windows | Token-aware chunking with overlap, lossless profiles only. HF-style stride overflow is absent. The alignment contract should refuse WordPiece chunking (inferred from source, not tested). | TokenChunker.java:36-48; TokenAlignment.java:28-48 |
| Offsets and source alignment | UTF-16 and UTF-8 ranges for lossless profiles. Refused for lossy spans and synthetic prefixes, which includes WordPiece. | TokenAlignment.java:28-64; BurrToken-2.0.0.md:346 |
| Streaming decode | Generic `StreamDecoder`. WordPiece decoding matched llama.cpp for GGUF but is not compared with Hugging Face. | BurrToken-2.0.0.md:371 |
| Incremental encoding | `TokenSession` is generic. Not verified for WordPiece. | BurrToken-2.0.0.md:346 |
| Strict refusal | Unknown keys and shapes are refused, but the message is generic | TokenizerJson.java:34-35 |

### MiniLM compared with the second BERT-family profile

The mxbai and nomic GGUF definition and the MiniLM JSON definition share `SubwordSegmenter.wordPiece`. That exposes these hard-coded assumptions:

1. One normalization order serves both routes. It is right for llama.cpp and wrong for the Hugging Face reference (SubwordSegmenter.java:133-135).
2. Special tokens are recognized by spelling (`[CLS]`, `[SEP]`, `[PAD]`; HuggingFaceDefinition.java:218-219).
3. The word limit must be exactly 100 (:217).
4. BOS and EOS are mapped to CLS and SEP (:242), so `addBos` produces a half-framed sequence.
5. Mark deletion and NFD truncation follow llama.cpp (H1, H2).

Classification is pinned to llama.cpp b12977 and feeds the definition identity (TokenizerDefinition.java:328). Any correction for the JSON route needs a new schema version so the GGUF identity `916484dd…` does not change.

### Consumer needs

Read-only survey of the local checkouts. Paths are consumer-relative.

| Consumer and revision | BurrToken use | Own tokenizer code | Needs from BurrToken | Keeps |
| --- | --- | --- | --- | --- |
| DynamisNPU `main` `5ff7e02`; EX-2 example | None in the core (`docs/architecture/DynamisNPU-Architecture.md:34`). EX-2 measured 2.1.0 only. | EX-2's example-local WordPiece tokenizer | MiniLM WordPiece with single-sentence model inputs (WP1–WP5); an embedding workload is planned (`docs/roadmap/DynamisNPU-Roadmap.md:178`) | Tensors, execution, pooling, similarity |
| EI `main` `2c329f5`; local `release/0.4.0` `80cd27f` | `main`: none. The unpushed branch pins legacy `org.dynamisengine:burr:0.1.0` (`pom.xml:31,39`) | `LlamaTokenizer` on `main` | Exact Llama 3.1 IDs and decoding. Later Qwen3 and Gemma 3, with SentencePiece in Phase 6 (`docs/roadmap.md:30,463`), and incremental encoding in Phase 7 (`:498`) | Chat rendering (`:505`), KV validity |
| Barista (no git repository) | None, by design (`docs/roadmap/Barista-Roadmap.md:86`) | None | Through EI only. Streaming text needs valid detokenizer segments (`Barista-Architecture.md:204`) | Product policy |
| NNJava `main` `0e503c0`; local integration branch `6d1eb4b` | `main`: none. A separate, unpushed integration branch pins 2.0.0 and replaces NNJava's encoder. That is the source of the 2.1.0 replay. | `nnjava-tokenizers` byte-level BPE on `main` | Custom byte-level BPE and control subsets (2.1.0). Later SentencePiece and incremental decoding (`docs/llm-roadmap.md:86`) | Framing, packing, loss masks (`:89-90`); chat templates as caller data (`:93`) |
| LiteraryNLP `main` `4ab9e2b` | Optional module pins the staged, unpublished `burrtoken:1.1.0` (`literarynlp-burrtoken/pom.xml:44-46`). Counts for gpt-2, qwen2 and llama-bpe. WordPiece, SentencePiece and Unigram are refused by its own checks. | Its own GGUF reader. UTF-8 and UTF-16 subword offsets from `tokenBytes`. A Hugging Face-exact `WordPieceTokenizer` with a character-class table captured from `tokenizers` 0.23.3. `MiniLmEmbedder` with padding, attention mask and type IDs. | WordPiece with framing, right truncation and UTF-16 spans. Its migration plan (`docs/ONNX.md:415-445`) describes BurrToken as Llama-only under the old package. | Document offsets, citations, evidence packets |
| TheTomoeProject `main` `5957ff4` | Loads a pinned 1.1.0 JAR reflectively (`src/main/java/tomoe/archive/BurrCounter.java:11-13,63`). Llama 3.1 counts only. | None. Byte estimate as fallback. | Exact counts. It executes Qwen2.5 and Mistral through Ollama while counting in Llama 3.1, so choosing the counting definition is Tomoe's decision. | Packets, budgets, Ollama chat rendering |

Findings:

- **Two consumers wrote their own BERT WordPiece and MiniLM input preparation.** EX-2 and LiteraryNLP both did, each matching the Hugging Face reference. This is the strongest reuse case in the survey.
- **No consumer uses 2.1.0.** EI's branch uses legacy 0.1.0. LiteraryNLP and Tomoe use the staged, unpublished 1.1.0. NNJava's branch uses 2.0.0. EX-2 and LiteraryNLP planned against outdated descriptions of BurrToken.
- **T4 conflict.** Both statements are partly right. NNJava `main` does not use BurrToken. An unmerged local branch does, and 2.1.0 qualified that branch's encoder record.
- **Not required by any consumer:** sentence pairs and overflow windows. Offsets for WordPiece are needed only if LiteraryNLP moves its tokenizer into BurrToken.
- **Owned by consumers:** model admission, chat rendering, KV validity, training packing, evidence interpretation and application policy all stay where they are.

## 4. Priorities and next commission (BG0.4)

### Top five findings

| Rank | Finding | Blocked consumers | Silent wrong result | Evidence | Reuse | Effort | Kind |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | The publisher's MiniLM file is refused, with a generic message (WP1) | EX-2; LiteraryNLP if it migrates | No, it fails loudly | Observed, Source | Most BERT exports declare truncation and padding | Small | Next development |
| 2 | Control characters are handled in the wrong order on the JSON route (WP2) | EX-2 | Yes: 404 of 3,000 fuzz inputs | Observed, reconciled exactly | Every Hugging Face BERT profile | Small, plus a schema version | Next development |
| 3 | No optional model-input preparation, and `RAW` half-frames BERT (WP4) | EX-2, LiteraryNLP | Yes, with RAW or masks built from PAD IDs | Observed, Source | Both consumers reimplemented it | Medium | Later development |
| 4 | Unicode classification provenance: U+2E52 observed, H1–H4 open (WP3) | None yet | Yes, on rare and multilingual text | One observation, four hypotheses | LiteraryNLP's reference-captured class table shows one method | Medium | Research, then qualification |
| 5 | Capabilities are described inconsistently across versions and consumers | EX-2 and LiteraryNLP planned against old descriptions | Indirectly | Source | Every consumer | Small | Immediate documentation |

WP5 turns findings 1–4 into a claim. Until it passes, everything stays experimental.

### Work by kind

- **Immediate qualification and documentation.**
  - With EX-2's agreement, adopt its frozen corpus by digest ([section 6](#6-evidence-digests)) as WP5's input.
  - State in the User Guide that Hugging Face BERT parity needs `parseSpecial=true` and an explicit SEP.
  - Add the [versioned capability matrix](BurrToken-Roadmap.md#versioned-capability-matrix-proposed).
- **Later development.** WP1, WP2 and WP4. Then, as follow-ups: sentence pairs, rectangular batches, cased BERT, WordPiece UTF-16 spans for LiteraryNLP, and performance on a packed path.
- **Research.** H1–H4, Unicode table pinning and its reproducibility cost, and a general stage abstraction.
- **Deliberate exclusions.**
  - Universal Hugging Face compatibility and arbitrary normalizer pipelines.
  - Parsing sidecar configuration files.
  - Tensor shape, dtype and binding.
  - Chat rendering, KV validity, training packing, and document offsets beyond the tokenizer.
  - WordLevel, tiktoken rank files and standalone SentencePiece models, until a consumer asks.

### Recommended next commission

**BG1: WP1 and WP2 for the pinned MiniLM file.** The scope is bounded:

- Accept the declared `truncation` and `padding` as recorded settings. Raw encoding never applies them, and they stay out of the encoding identity. Refuse unknown fields by key.
- Correct the control order for the JSON route only, under a new `burr.hf-wordpiece` schema version. The GGUF route and its identity `916484dd…` stay unchanged.
- Qualify on the unchanged file against the 3,209 frozen EX-2 inputs, reused by reference. The expected result is 3,208, with U+2E52 left as a documented open item.
- Rerun the GGUF WordPiece, JSON and release regressions.

BG1 adds no model-input API and makes no release. WP3 and WP4 then follow as separate commissions.

## 5. Inspection record (BG0.5)

**Inspected, read-only:**

- This repository at `f1d6f2c`: the cited sources, tests, qualification scripts, guides, roadmaps and the 2.0.0 and 2.1.0 records.
- Local Git refs. Nothing was fetched.
- The manifest of EX-2's downloaded 2.1.0 JAR, which has the published digest.
- The 23 December ledger.
- From EX-2:
  - its report, which matches the supplied SHA-256 and is unchanged since 13:15;
  - its freeze note and the pinned MiniLM metadata files;
  - the frozen inputs, result records and stored dumps.

  Three scratch scripts using only the Python standard library recounted the dumps. They ran outside both repositories and executed no project or model code.
- Six consumer checkouts.

**Not inspected:**

- EX-2's Java tokenizer source and its model-execution results.
- The source of `tokenizers`, Transformers, sentence-transformers and llama.cpp. Statements about their pipelines are marked as hypotheses.
- Upstream Git branches and tags.
- Any model weights.

**Still needs live qualification:**

- Gates 1–5.
- H1–H4.
- Framed arrays.
- WordPiece decoding against Hugging Face.
- How each pipeline applies its declared limits.

**Process notes:**

- Early on, two plain `git status` runs in the primary BurrToken checkout and one in the 2.0.0 worktree may have refreshed index timestamps. Content and uncommitted work were unchanged. Later commands used `--no-optional-locks`.
- Work paused from 13:31 to 17:17 Toronto across the Inferrax, NCM-2R, EX-1, EX-2 and IRX-1 windows. It resumed after IRX-1's verified release and a single check that no window was active.
- At Larry's direction, one message asked Inferrax to include BG0 in its release notice. There were no bookings and no lock operations.
- This branch changes only this audit and the roadmap. No production, test or consumer file changed.

## 6. Evidence digests

All values are SHA-256 unless they are definition IDs. EX-2 items are named as they appear in the EX-2 review package.

| Item | Digest or ID |
| --- | --- |
| BurrToken 2.1.0 JAR | `5ddd117a49295a028c651445a9ff7f93c856f1f4b963e1b130cf55ed3cc50697` |
| EX-2 report, BurrToken WordPiece gaps for 2.2.0 | `6ef8b5401bc47eaaa18258192041a1af8fae95b01b8adb7ecf218b5596c052bb` |
| MiniLM `tokenizer.json` | `be50c3628f2bf5bb5e3a7f17b1f74611b2561a3a27eeab05e5aa30f411572037` |
| MiniLM `vocab.txt` | `07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3` |
| MiniLM `tokenizer_config.json` | `acb92769e8195aabd29b7b2137a9e6d6e25c476a4f15aa4355c233426c61576b` |
| MiniLM `special_tokens_map.json` | `303df45a03609e4ead04bc3dc1536d0ab19b5358db685b6f3da123d05ec200e3` |
| MiniLM `sentence_bert_config.json` | `fc1993fde0a95c24ec6c022539d41cf6e2f7c9721e5415d6fb6897472a9cd4b7` |
| MiniLM `config.json` | `953f9c0d463486b10a6871cc2fd59f223b2c70184f49815e7efbcab5d8908b41` |
| MiniLM `modules.json` | `84e40c8e006c9b1d6c122e02cba9b02458120b5fb0c87b746c41e0207cf642cf` |
| MiniLM `config_sentence_transformers.json` | `061ca9d39661d6c6d6de5ba27f79a1cd5770ea247f8d46412a68a498dc5ac9f3` |
| MiniLM `1_Pooling/config.json` | `4be450dde3b0273bb9787637cfbd28fe04a7ba6ab9d36ac48e92b11e350ffc23` |
| Derived `tokenizer.json` (truncation and padding null) | `6681992d…`, as EX-2 records it |
| Derived definition | `burr.hf-wordpiece.v1:f6cd65f34e4f2f71ebfee6cbde10adf8573b51f94d53f4aba8449dfdfd11a5bd` |
| mxbai and nomic GGUF definition | `burr.bert-wordpiece.v1:916484dd490280929140141fdbf0ded475265001795d3f2ae2cce65c66829e3f` |
| Frozen `cases.tsv` (46) | `552ceb67847128d8bb0a8795f98123c81751437814f39a88eebcaf45a8a67aa3` |
| Frozen `cases.json` | `16db959efbd4b4df651ca44522a82d004c981d778b54eab358d4b047810cc1ba` |
| Frozen `fuzz.tsv` (3,000) | `5c7cd4ebf4dc3da63b182b41a40ded58d243c3263b0f65d35b4d5982d0248c15` |
| Frozen `probe.tsv` (152) | `02af4e3fe9a69ac300d2132fceb63448d6f4263bc1a5397d82d3c3757b5c3c69` |
| Frozen `special.tsv` (11) | `a2d1e2b2d04e9675342430ac27d968648539d29dcc2a7cb8539b5d0cffc675be` |
| `BurrDump.java` | `d2dda688cf02268a0251bf8d13364d7c8d6b37e3747449a52b022389b38a193b` |
| `TokDump.java` | `1220127bbd17125e098a6a43c30e48337870c17b68949ada8c108bb3052d2c05` |
| `ex2_tokcheck.py` (reference harness) | `2a35f9ed114fc7dc23c48df058082a5f05be558db02fa148f0d0edc42f46fa76` |
| `ex2_cases.py` | `b54f84630ebcd35718715f5da629b4c95ed29bf89c4943f3b9772e147d04d5d1` |
| Result `tokenizer-parity-final-cases.json` | `0ba6bdae1a00dabd2a4bcc5f51f69184fff7ab8c6f37abae477c5df54af62247` |
| Result `tokenizer-parity-final-fuzz.json` | `a9d9b9379a8f2b55912ed719996c018a604dfe079f567f8566e9c2cefbe05f23` |
| Result `tokenizer-parity-final-probe.json` | `4d45fbf03041fe133a41614cbcd4bc29b71aeeeb68fb401ab06c1822733241a3` |
| Result `tokenizer-parity-final-special.json` | `83967c0da2f924e6f8c555b051a8137f8b81286b55520d8f73f912f8570f2f9c` |
| Result `tokenizer-parity-special-burr-raw.json` | `9e995f22f880a2470692dfeb28a2d39f16265c8f4667353162eeef60ad22489a` |
| Astra 23 December ledger | `37c85bfc362df8d3fd61f5bb2cf66081663a4bb57500a17d9bd02676391d3504` |
