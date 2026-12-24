# BurrToken 2.1.0

[Download v2.1.0](https://github.com/ljramones/BurrToken/releases/tag/v2.1.0) · [Install](../../../README.md#install) · [User guide](../../../docs/User-Guide.md#custom-definitions-and-control-subsets) · [SHA-256 checksums](SHA256SUMS)

The release source is `255c62f623df1b16b9319d3c0672c3ae3b82620e`. The additional record commit on main contains the qualification results. Use JDK 25 and the Maven coordinates `org.dynamisengine:burrtoken:2.1.0`.

## Changes since 2.0.0

- `TokenizerDefinition.customBpe` defines byte-level BPE in application code. `Splitting.none()` merges all ordinary text between controls as one piece, `Splitting.pattern(regex)` splits with a Java expression supplied by the caller and `Splitting.family(name)` applies a named family's rules. Optional NFC, NFD, NFKC or NFKD normalization applies to the ordinary text between controls. Token types are used as given, and the definition ID records the splitting and normalization.
- New `encode`, `count`, `encodeUtf8` and `countUtf8` overloads take a set of control spellings and recognize only those, longest first. Listing every control gives the existing result. Failure positions refer to the whole input.

These are the capabilities NNJava's own byte-level BPE encoder offered before BurrToken replaced it. The API is additive. Existing definitions keep their identities, IDs and encoder paths, and code compiled against 2.0.0 runs unchanged. To roll back, restore the [v2.0.0](https://github.com/ljramones/BurrToken/releases/tag/v2.0.0) dependency pin together with client code that predates the new API.

## Qualification on 23 December 2026

| Check | Result |
| --- | --- |
| [Staging](stage.json) | Two clean offline builds agreed on both JARs and the Maven archive. A third clean build from a fresh source export produced the same runtime. The recursive release leak scan passed. |
| Unit tests | 169 passed, zero failures, errors or skips. Nine new tests cover the custom definitions and control subsets. |
| [Independent qualification](qualification.json) | Fresh Llama 3.1 8B Instruct Q4_K_M reference output matched the pinned llama.cpp build. 2,660 encodes, 5,320 decodes, 128,256 pieces per display mode, 37,754 streaming comparisons, both ID ledgers and all 28 historical capture hashes passed. The altered classifier was detected. Every result except the version, source and file checksums equals the 2.0.0 record. |
| Packaged consumers | An independent Maven project loaded both 2.1.0 JARs from an empty local repository. PlanningReplay, the quick start and CoverageReplay, compiled against the released 2.0.0 JAR, ran on 2.1.0 in scalar and vector JVMs. |
| Additional vocabulary coverage | CoverageReplay matched fresh llama.cpp b12977 reference output across 14 fixtures in scalar and vector JVMs with zero ID or decode differences, and every pinned definition ID was unchanged. Strict refusals were preserved: 1,834 for SmolLM2 and 3,076 for Falcon. |
| User workflows | PlanningReplay passed in both modes on Llama 3.2, Qwen3 and GPT-OSS. The Java quick start ran on all three. |
| NNJava parity | A custom definition with `Splitting.family("smollm")`, built from the pinned SmolLM2-135M `tokenizer.json` (SHA-256 `9ca9acddb6525a19…`), reproduced NNJava's frozen record of its replaced encoder (SHA-256 `cf31d9187dc19735…`) in scalar and vector JVMs: 4,132 inputs, 360 refusals and 303,593 IDs with zero mismatches. The record was matched with every control listed, with all-or-none parsing and with an empty set, and 3,772 single-control subsets matched separate encoding around that control. [Replay](NnjavaFrozenReplay.java) · [export](nnjava_export.py) |

Repeat staging and qualification using the [release procedure](../0.1.0/README.md#reproduce-the-staged-result) with the source revision above, this version's filenames and a fresh output directory. Compare the output with the checksums in this directory. The [profile guide](../../../docs/roadmap/BurrToken-2.0.0.md#native-reference-results) describes the additional vocabulary inputs. For the NNJava replay, run `nnjava_export.py` on the two pinned files, compile `NnjavaFrozenReplay.java` against the runtime JAR and pass it the output directory.

## Performance

No 2.1.0 performance figures are claimed. Custom definitions use the general encoder (`EncoderPath.REFERENCE`). The paths and timing status of existing definitions are those of 2.0.0.
