# BurrToken

BurrToken **2.2.0** is a Java 25 library for encoding, decoding and counting tokens locally. Load a trusted tokenizer, check how much text fits and assemble evidence with source citations. The runtime uses only the JDK. You supply the vocabulary. No model inference or network service is required.

[Install](#install) · [User guide](docs/User-Guide.md) · [Runnable Java example](examples/QuickStart.java) · [2.2.0 release notes](docs/roadmap/BurrToken-2.2.0.md) · [Tokenizer coverage](docs/roadmap/BurrToken-2.0.0.md#tokenizer-coverage-audit) · [Historical measurements](#speed)

Version 2.2.0 adds two experimental features, demonstrated only for all-MiniLM-L6-v2: loading the publisher's Hugging Face WordPiece `tokenizer.json` with the reference's normalization, and [fixed-width BERT model inputs](docs/User-Guide.md#bert-model-inputs-experimental) for single sentences, pairs and batches. Version 2.1.0 added [custom byte-level BPE definitions](docs/User-Guide.md#custom-definitions-and-control-subsets): no splitting, an application-supplied expression or a named family's rules, with optional Unicode normalization. It also added encoding that recognizes only chosen control spellings. Version 2.0.0 added strict UTF-8 input, file loading, incremental edits, document processing and evidence planning over the published 1.0.0 API. Performance comparisons for 2.0.0, 2.1.0 and 2.2.0 are pending. Earlier timings below apply only to the specified older builds.

## How BurrToken works

### What tokenization is

Language models never see letters. They read a list of whole numbers, each standing for a piece of text called a
*token*. Every model has a fixed vocabulary of these pieces: 128,256 for Llama 3, 49,152 for SmolLM2. Common words are
one piece, rarer words are built from a few, and in most vocabularies every single byte is a piece too, so any text
at all can be written. *Tokenizing* turns text into those numbers, and *decoding* turns the numbers a model writes back into text.

Here is one sentence as two models see it. A `␣` marks a space, which belongs to the word after it.

| Model | Tokens for `Tokenizers turn text into numbers, 12345 at a time.` | Count |
|---|---|---:|
| Llama 3 | `Token` `izers` `␣turn` `␣text` `␣into` `␣numbers` `,` `␣` `123` `45` `␣at` `␣a` `␣time` `.` | 14 |
| SmolLM2 | `Token` `izers` `␣turn` `␣text` `␣into` `␣numbers` `,` `␣` `1` `2` `3` `4` `5` `␣at` `␣a` `␣time` `.` | 17 |

The pieces differ, and so do the numbers: `␣text` is 1495 for Llama 3 and 1694 for SmolLM2.

### Why it has to be exact

A model learns from the numbers, not from the text. If a tokenizer cut `12345` into `123` `45` for a model trained on
`1` `2` `3` `4` `5`, the model would receive a pattern it has never seen. Its answers would get worse with no error
anywhere. A tokenizer is therefore either exactly right, number for number, or wrong. It also sets cost and speed:
prompts, context windows and training budgets are all counted in tokens, and every word of a training corpus passes
through the tokenizer before the model sees it.

### How it is done

```mermaid
flowchart LR
    text["Text"] --> special["1 · Take out special markers,<br/>such as end of turn"]
    special --> split["2 · Split into words<br/>by the model family's rules"]
    split --> known{"3 · Is the word<br/>in the vocabulary?"}
    known -- yes --> ids["Token IDs"]
    known -- no --> merge["4 · Start from single bytes and<br/>join the best-ranked pair,<br/>again and again"]
    merge --> ids
    ids --> model["Language model"]
    model -- "the IDs it writes" --> decode["5 · Decode<br/>IDs to bytes to text"]
```

1. **Special markers** such as the end of a chat turn have their own numbers. They are found first, when the caller asks.
2. **Splitting** follows rules that differ between model families: where letters end, how many digits stay together,
   and where spaces and punctuation go. Llama 3 keeps up to three digits together; SmolLM2 cuts every digit apart.
3. **Looking up**: a word that is itself in the vocabulary becomes its number.
4. **Merging**: any other word starts as single bytes. The model's ranked list of merges, learned from its training
   text, joins the best-ranked neighbouring pair again and again until nothing more joins. This method is byte-pair
   encoding (BPE), used by Llama, Qwen, GPT-2, gpt-oss and many others.
5. **Decoding** turns each number back into its bytes and joins them into text, also piece by piece as a model writes.

### What is different about BurrToken

```mermaid
flowchart TB
    file["Model file<br/>vocabulary, merges and family name"] --> prepare["Prepare: check the family, compute the fingerprint"]
    prepare --> check{"Can the fast encoder give<br/>exactly the reference's IDs?"}
    check -- "yes, shown at preparation" --> fast["Fast encoder<br/>whole words first, remembers recent words,<br/>merges words side by side"]
    check -- no --> reference["Reference encoder<br/>step by step, as llama.cpp does"]
    fast --> same["The same IDs as llama.cpp"]
    reference --> same
```

- **Exact, and checked.** Every supported family is compared with llama.cpp, the open-source engine many people use to
  run models on their own machines, number for number on thousands of texts in many scripts. That includes the cases
  where the result surprises: llama.cpp treats some tokens as control markers by their name alone, and BurrToken does too.
  A portable conformance suite of 665 Llama cases, with every option, ships with each release so that any other
  implementation can be checked the same way.
- **Refuses rather than guesses.** An unknown family, broken text, or a byte that a vocabulary cannot write stops with
  an error that says where, never with quietly changed numbers. Dropping such bytes, as llama.cpp does, is an option
  the caller must ask for.
- **A fingerprint for every tokenizer.** Each prepared tokenizer has an identity computed from its rules, vocabulary and
  settings. The trainer (NNJava) and the inference engine (ExpressoInference) compare it before they exchange a single
  number.
- **Two encoders, one answer.** A plain reference encoder serves every family. A fast encoder looks up whole words
  before merging, remembers words it has seen and merges several words side by side. It finds word boundaries 64 bytes
  at a time with bit operations and Java's Vector API. It is used only where BurrToken has shown, when
  the tokenizer is prepared, that it cannot change a number.
- **Small and self-contained.** One runtime JAR, pure Java 25, no native code and no other libraries. The
  vocabulary comes from the model file the caller already has; BurrToken never ships one.
- **Private by default.** A plain call forgets the text when it returns. An encoder that remembers words to save time
  belongs to one caller, and a shared word table is meant for one trusted job, such as a training run, never for
  different users.

The fast encoder builds on ideas published by Gigatoken (Marcel Rød), Hugging Face Tokenizers and tuetoken
(Vadim Borisov); the code is BurrToken's own. See [the packed encoder notes](docs/research/Burr-Packed-Encoder.md#credit) and
the [prior-art survey](docs/research/Burr-Tokenization-Prior-Art.md).

## Install

Use JDK 25. Download the Maven archive and checksum file from [GitHub Releases](https://github.com/ljramones/BurrToken/releases/tag/v2.2.0). The distribution is outside Maven Central. With GitHub CLI and Maven, run in an empty directory.

```sh
gh release download v2.2.0 --repo ljramones/BurrToken -p burrtoken-2.2.0-maven.zip -p SHA256SUMS
grep '  burrtoken-2.2.0-maven.zip$' SHA256SUMS | shasum -a 256 -c - &&
  unzip burrtoken-2.2.0-maven.zip
```

After successful verification, install the runtime locally.

```sh
(cd burrtoken-2.2.0/repository/org/dynamisengine/burrtoken/2.2.0 &&
  mvn install:install-file -Dfile=burrtoken-2.2.0.jar -DpomFile=burrtoken-2.2.0.pom)
```

```xml
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>burrtoken</artifactId>
    <version>2.2.0</version>
</dependency>
```

From 1.0.0 the Java package and module name are `org.dynamisengine.burrtoken`, and the conformance suite is `org.dynamisengine.burrtoken.conformance`. Code written for Burr 0.1.0 or BurrToken 0.2.0, which used `org.dynamisengine.burr`, moves by changing its imports (and, from 0.1.0, the artifactId). Keep the existing definition pin for the same qualified tokenizer and options. Run with `--add-modules jdk.incubator.vector` to use the Vector API path; without it, BurrToken uses its scalar path and returns the same IDs.

When upgrading from 1.0.0, check handling of the new `UTF8_INDEX` failure unit. An exhaustive `switch` over `TokenizerFailure.Unit` with no `default` branch no longer compiles against 2.0.0, and a copy compiled against 1.0.0 throws `MatchException` if a byte failure reaches it. Give such a switch a `default` branch.

Version 2.1.0 only adds API: `TokenizerDefinition.customBpe`, `Splitting`, and `encode`, `count`, `encodeUtf8` and `countUtf8` overloads that take a set of control spellings. Existing definitions keep their identities and IDs, and 2.0.0 code runs unchanged.

Version 2.2.0 only adds API: `Tokenizer.modelInputs()`, `Tokenizer.provenance()` and the types `ModelInputs`, `ModelInput`, `ModelInputBatch` and `ModelInputOptions`. Every GGUF, BPE, SentencePiece, Unigram and Gemma definition keeps its identity, IDs and counts. One experimental identity changes on purpose: Hugging Face `tokenizer.json` WordPiece definitions move from `burr.hf-wordpiece.v1` to `burr.hf-wordpiece.v3`, and a stored v1 pin fails with `IDENTITY_MISMATCH`. Review the new identity and re-pin it, as the [2.2.0 release notes](docs/roadmap/BurrToken-2.2.0.md#upgrade-and-rollback) describe. To roll back, depend on 2.1.0 again and restore the v1 pin.

### Conformance suite

The optional conformance suite replays the Llama 3.1 conformance cases through your own tokenizer facade; see the [conformance guide](qualification/conformance/README.md). After verifying the ZIP, install it from the same directory as the `conformance` classifier and use it on the test class path.

```sh
(cd burrtoken-2.2.0/repository/org/dynamisengine/burrtoken/2.2.0 &&
  mvn install:install-file -Dfile=burrtoken-2.2.0-conformance.jar -DgroupId=org.dynamisengine \
    -DartifactId=burrtoken -Dversion=2.2.0 -Dpackaging=jar -Dclassifier=conformance)
```

```xml
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>burrtoken</artifactId>
    <version>2.2.0</version>
    <classifier>conformance</classifier>
    <scope>test</scope>
</dependency>
```

## UTF-8 input

`encodeUtf8(bytes, offset, length, options)`, on `Tokenizer` and on `TokenEncoder`, encodes a slice of a byte array as UTF-8 text. It returns exactly the IDs `encode` returns for the same text as a String, under every option. Use it when the text arrives as bytes, from files, network requests or native callers.

- **Strict.** Malformed UTF-8 (RFC 3629: overlong forms, surrogates, values above U+10FFFF, cut-short sequences) is refused with `MALFORMED_INPUT`, never replaced. The failure's unit is `UTF8_INDEX`, and its position is the first byte of the bad sequence, counted from `offset`. Other failures, such as a missing byte in SmolLM2, also report a byte position.
- **Bounds.** Only the slice is read. A slice outside the array throws `IndexOutOfBoundsException`. The caller's array is neither changed nor referenced after the call.
- **Fast path.** Version 1.1.0 checks and encodes UTF-8 directly for packed Llama 3.1 and 3.2. Version 2.0.0 adds direct input for packed GPT-2, SmolLM2 and eligible Qwen2, Qwen3 and GPT-OSS GGUF vocabularies. Use `tokenizer.utf8Path(options)` in 2.0.0 to check whether the prepared encoder consumes bytes directly or decodes them strictly first.
- **What it keeps.** `Tokenizer.encodeUtf8` keeps nothing after the call. Its scratch space is dropped, not zeroed. A `TokenEncoder` keeps a copy of the text, even of a call that failed, until `clear()`, which zeroes its buffers. Buffers it outgrew earlier, and copies made by the garbage collector, are not zeroed, so `clear()` is not a secure erase.

## Build and verify

Run `./mvnw clean verify` with JDK 25 to build the runtime and run the JUnit 5 tests. Once Maven has cached the build dependencies, `./mvnw -o clean verify` repeats the build offline. The build produces `target/burrtoken-2.2.0.jar`. Java sources use four spaces and tests use names such as `TokenizerTest.java` under `src/test/java/`. The build has no configured formatter.

The application supplies a trusted tokenizer file or definition. BurrToken encodes text, decodes bytes and streams committed IDs. See the [Java API and usage example](qualification/scalar/README.md), [implementation status](docs/implementation/STATUS.md), [1.1.0 release evidence](qualification/releases/1.1.0/README.md), [1.0.0 release evidence](qualification/releases/1.0.0/README.md), [0.2.0 release evidence](qualification/releases/0.2.0/README.md), [0.1.0 release evidence](qualification/releases/0.1.0/README.md) and [portable conformance suite](qualification/conformance/README.md).

## Supported tokenizer families

Use `Tokenizer.load(path)` with a supported local GGUF or tokenizer JSON configuration. The table lists the established GGUF families. Check the [full matrix](docs/roadmap/BurrToken-2.0.0.md#tokenizer-coverage-audit) for tested revisions, experimental loaders and limitations.

| Family (`tokenizer.ggml.pre`) | Checked with these model files | Encoder | Since |
|---|---|---|---|
| `llama-bpe` | Llama 3.1 8B Instruct, Llama 3.2 1B Instruct | Fast (scalar and vector), qualified | 0.1.0 |
| `smollm` | SmolLM2 135M | Fast (scalar and vector) | 1.0.0 |
| `gpt-2` | GPT-2 (llama.cpp's test vocabulary) | Fast (scalar and vector) | 1.0.0 |
| `qwen2` | Qwen3 0.6B | Packed when eligible | 1.0.0 |
| `gpt-4o` | gpt-oss 20B | Packed when eligible | 1.0.0 |

Llama 3.2 has exactly the Llama 3.1 tokenizer and gets the same identity, so 0.1.0 already serves it. The fast encoder
serves a family only when its own checks at preparation show that it cannot change an ID; other families use the
reference encoder.

Some vocabularies, such as SmolLM2's, have no token for a few bytes. Text containing one is refused, so training data
never loses text unnoticed; `EncodeOptions.skipMissingBytes` drops such bytes instead, as llama.cpp does.

See the [user guide](docs/User-Guide.md) for experimental SentencePiece and additional BPE profiles, and for the experimental Hugging Face WordPiece route and BERT model inputs, which 2.2.0 demonstrates for all-MiniLM-L6-v2 only.
How each family was checked: [qualification/profiles](qualification/profiles/README.md).

## Release and consumer status

**29 December 2026.** Publishing a release, verifying its download, testing a consumer's adapter and the consumer accepting it are separate steps. This table shows which have happened.

| Version | Published | Download verified | Consumer adapter tests | Consumer acceptance |
| --- | --- | --- | --- | --- |
| Burr 0.1.0 | Yes, 18 December ([v0.1.0](https://github.com/ljramones/BurrToken/releases/tag/v0.1.0)) | Yes, byte-identical to the qualified staging | ExpressoInference: Gates A–E passed on the staged bytes, 16 December, including all four live captures | EI 0.4.0 approved it on conditions, two of which are not yet recorded as met. EI 0.4.0 is not yet published |
| BurrToken 2.2.0 | [GitHub release](https://github.com/ljramones/BurrToken/releases/tag/v2.2.0) | See the release checksums | [Qualification record](https://github.com/ljramones/BurrToken/tree/9998611ef40ac0608751bccb3cc3a5d247e2240b/qualification/releases/2.2.0) | Separate per consumer |
| BurrToken 2.1.0 | [GitHub release](https://github.com/ljramones/BurrToken/releases/tag/v2.1.0) | See the release checksums | [Qualification record](qualification/releases/2.1.0/README.md) | Separate per consumer |
| BurrToken 2.0.0 | [GitHub release](https://github.com/ljramones/BurrToken/releases/tag/v2.0.0) | See the release checksums | See release notes | Separate per consumer |
| BurrToken 1.1.0 | Staged locally | [Qualification record](qualification/releases/1.1.0/README.md) | See record | Separate per consumer |
| BurrToken 1.0.0 | Yes, 19 December ([v1.0.0](https://github.com/ljramones/BurrToken/releases/tag/v1.0.0)) | Yes, and installed into an empty Maven repository. EI's qualification command passed on the staged bytes | None yet | None yet. EI moves when its Phase 5 opens, changing its imports and artifactId |
| BurrToken 0.2.0 | Yes, 18 December ([v0.2.0](https://github.com/ljramones/BurrToken/releases/tag/v0.2.0)) | Yes, and installed into an empty Maven repository | None yet | None yet. Superseded by 1.0.0 |

NNJava does not use BurrToken yet. Its adoption (roadmap T4) needs a named training workload and has not been qualified. Details: [implementation status](docs/implementation/STATUS.md).

## Speed

`Tokenizer.encode` uses the packed encoder by default and forgets everything when it returns. `newEncoder()` gives an encoder that remembers the words it has seen until `clear()`, which pays off when the same text comes back, as with a chat prompt that grows each turn. Keep one per session. `newEncoder(WordTable)` shares remembered words between encoders within one trusted job, such as preparing a training corpus; never share one between users. See [choosing an encoder](qualification/scalar/README.md#choosing-an-encoder). The [research note](docs/research/Burr-Packed-Encoder.md) explains how the encoder works and credits the projects whose ideas it uses.

Scored benchmarks, Apple M4 Max, one thread. They timed the classes released as 0.2.0. Versions 1.0.0 and 1.1.0 run the same Llama encoder for `encode`: an unscored side-by-side check on 19 December, on the same new-text documents, found 1.0.0 no slower than 0.2.0 on either path. The `encodeUtf8` figures below were measured on its X13 prototype, not on the released classes.

**New text** (night of 18 December). Each request encodes a different document of about 4,096 or 32,768 tokens that no encoder had seen before, which is what training data and real prompts look like. Noise between identical builds was up to 5.6% at 4K and 3.2% at 32K, and every comparison below is clear of it.

| Comparison, new text | 4K documents | 32K documents |
|---|---|---|
| BurrToken (`encode`) vs llama.cpp | 57 µs vs 658 µs: **11.5× faster** | 403 µs vs 5.17 ms: **12.8× faster** |
| BurrToken vs Burr 0.1.0 | 58 µs vs 704 µs: **12.1× faster** | 406 µs vs 6.30 ms: **15.5× faster** |
| Vector API vs scalar path | 61 µs vs 65 µs: 6.1% faster | 410 µs vs 451 µs: 9.4% faster |
| Remembering words (`newEncoder`) vs not | 47 µs vs 57 µs: 16.8% faster | 351 µs vs 422 µs: 16.8% faster |
| Remembering vs Hugging Face Tokenizers | 46 µs vs 68 µs: 32.6% faster | 362 µs vs 575 µs: 37.1% faster |
| Remembering vs Gigatoken | 47 µs vs 39 µs: takes 20% longer | 348 µs vs 314 µs: takes 11% longer |
| Remembering vs tuetoken | 47 µs vs 32 µs: takes 44% longer | 351 µs vs 259 µs: takes 36% longer |

Every encoder returned exactly the same IDs. Times in different rows come from different paired comparisons, so they differ slightly.

**UTF-8 bytes** (morning of 19 December, the X13 prototype of `encodeUtf8`). The same new-text documents, given as UTF-8 bytes, timed against three ways of encoding them as a String. The percentage is the median paired difference over the median time of the String way. Noise between identical builds was up to 3.8% at 4K and 4.3% at 32K. A result is too close to call when the blocks disagree on its direction or it does not exceed the noise.

| Comparison, new text | 4K documents | 32K documents |
|---|---|---|
| `encodeUtf8` vs `encode(new String(bytes, UTF_8))` | 59 µs vs 66 µs: 8.6% faster, too close to call | 389 µs vs 460 µs: **16.1% faster** |
| `encodeUtf8` vs `encode` with a strict UTF-8 decoder first | 59 µs vs 66 µs: **10.4% faster** | 399 µs vs 493 µs: **19.9% faster** |
| `encodeUtf8` vs `encode` of a String already made | 59 µs vs 62 µs: too close to call | 389 µs vs 406 µs: too close to call |
| Allocation per document, `encodeUtf8` vs `new String` first | 96 KB vs 172 KB: 44% less | 704 KB vs 1,614 KB: 56% less |

`new String` replaces malformed bytes with U+FFFD. `encodeUtf8` and the strict decoder refuse them instead.

**Repeated prompt** (night of 17 December). These results are for a repeated prompt: each prompt of 4,096 or 32,768 tokens was encoded again and again. The shared word table was not part of this run. Times are per encode; noise between identical builds was 0.5% at 4K and 0.7% at 32K, and every result below is clear of it.

| Encoder | 4K prompt | 32K prompt |
|---|---:|---:|
| llama.cpp | 497 µs | 4.77 ms |
| Burr 0.1.0 | 699 µs | 5.11 ms |
| BurrToken 0.2.0, scalar path | 44 µs | 269 µs |
| **BurrToken 0.2.0** (`encode`, Vector API) | **40 µs** | **232 µs** |
| Hugging Face Tokenizers | 39 µs | 343 µs |
| **BurrToken 0.2.0, remembering** (`newEncoder`) | **14 µs** | **121 µs** |
| Gigatoken | 13 µs | 100 µs |
| tuetoken | 11 µs | 82 µs |

BurrToken's default encoder is 12.5 times faster than llama.cpp at 4K and 20.6 times at 32K, and 17.6 and 21.9 times faster than Burr 0.1.0. Remembering words, it is 2.7 to 2.8 times faster than Hugging Face Tokenizers, which also remembers words. Gigatoken and tuetoken, which remember words too, are still faster: BurrToken takes 13 to 20% longer than Gigatoken and 36 to 46% longer than tuetoken. All of these returned exactly the same IDs.

Repeated text flatters encoders that remember words, so the new-text results are the ones to expect on real workloads. The development trials in the [research note](docs/research/Burr-Packed-Encoder.md) are not scored results.

[Benchmark method](docs/evaluation/Burr-M4-Benchmark-Process.md)

## Project concept

Read the [current concept](docs/concept/Burr-Concept.md) or the [original draft 0.1 PDF](docs/concept/Burr-Concept.pdf).

## Project design

The design proposal (0.1, 16 December 2026) describes Burr’s architecture, its encoding and decoding contracts, and how ExpressoInference would adopt it as the first consumer. Read it in [Markdown](docs/design/Burr-Design.md) or [PDF](docs/design/Burr-Design.pdf).

## Project roadmap

The [current roadmap](docs/roadmap/BurrToken-Roadmap.md) (updated 23 December 2026) shows each stage's owner, dependencies, status and evidence, and adds T8, native compilation. The [16 December proposal](docs/roadmap/Burr-Roadmap.md) ([PDF](docs/roadmap/Burr-Roadmap.pdf)) is the historical baseline. It holds the detailed criteria for T0–T7 and the checks ExpressoInference must pass before phase 5b-1. See also the [EI Phase 5x handoff](docs/roadmap/EI-5x-handoff.md).

Version 2.0.0 supports [packed GPT-OSS GGUF](docs/roadmap/BurrToken-2.0.0.md#packed-gpt-oss-gguf), [packed Qwen2 and Qwen3 GGUF](docs/roadmap/BurrToken-2.0.0.md#packed-qwen2-and-qwen3-gguf) and opt-in SentencePiece profiles.

Work in development, not released:
- [`feature/native`](https://github.com/ljramones/BurrToken/tree/feature/native) is T8: a native library built with GraalVM Native Image, a C interface and examples in C, C++, Python, Go and Rust. It is built and checked only on Apple-silicon Macs so far.

## Licence

BurrToken is licensed under the [Apache License 2.0](LICENSE). It adapts code from ExpressoInference (Apache 2.0) and uses character data generated with llama.cpp (MIT). See [NOTICE](src/main/resources/META-INF/NOTICE).
