# BurrToken 2.0.0

[Download v2.0.0](https://github.com/ljramones/BurrToken/releases/tag/v2.0.0) · [Install](../../../README.md#install) · [User guide](../../../docs/User-Guide.md) · [Quick start](../../../examples/QuickStart.java) · [SHA-256 checksums](SHA256SUMS)

The release source is `5f89191fe3cada30c327599b179fd2a2f04aced7`. The additional record commit on main contains the qualification results. Use JDK 25 and the Maven coordinates `org.dynamisengine:burrtoken:2.0.0`.

## Changes since the public 1.0.0 release

- Count or encode strict UTF-8 slices and Strings. Inspect the actual input path on a prepared tokenizer. Use incremental edits, independent batches and bounded document streams.
- Load trusted local GGUF and supported tokenizer JSON configurations. Check the [coverage matrix](../../../docs/roadmap/BurrToken-2.0.0.md#tokenizer-coverage-audit) for revision pins and experimental families.
- Reserve output capacity, compare counts across models, select evidence with four strategies and inspect selection diagnostics. Assemble cited context and trace tokens back to reversible source ranges.

The 1.1.0 artifacts were staged locally. Clients coming from 1.0.0 should handle the additional UTF8_INDEX failure unit in exhaustive switches. The earlier public rollback option is [v1.0.0](https://github.com/ljramones/BurrToken/releases/tag/v1.0.0). Restore the prior client code and dependency pin together if reverting a caller using new APIs.

## Qualification on 23 December 2026

| Check | Result |
| --- | --- |
| [Staging](stage.json) | Two clean offline builds agreed on both JARs and the Maven archive. A third clean checkout build produced the same runtime. The recursive release leak scan passed. |
| Unit tests | 160 passed, zero failures, errors or skips |
| [Independent qualification](qualification.json) | Fresh Llama 3.1 8B Instruct Q4_K_M reference output matched the pinned llama.cpp build. 2,660 encodes, 5,320 decodes, 128,256 pieces per display mode, 37,754 streaming comparisons, both ID ledgers and all 28 historical capture hashes passed. The altered classifier was detected. |
| Packaged consumers | An independent Maven project loaded both 2.0.0 JARs from an empty local repository. The bundled runtime installed byte-identically. Consumers compiled against 1.0.0 and staged 1.1.0 passed scalar and vector replay. |
| Additional vocabulary coverage | CoverageReplay matched previously generated b12977 reference outputs across 14 fixtures in scalar and vector JVMs with zero ID or decode differences. The explicit missing-byte skipping comparison for SmolLM2 and Falcon also checked strict refusals. |
| User workflows | PlanningReplay passed in both modes on Llama 3.2, Qwen3 and GPT-OSS. The Java quick start ran on all three. |

Repeat staging and qualification using the [release procedure](../0.1.0/README.md#reproduce-the-staged-result) with the source revision above, this version's filenames and a fresh output directory. Compare the output with the checksums in this directory. The [profile guide](../../../docs/roadmap/BurrToken-2.0.0.md#native-reference-results) describes the additional vocabulary inputs.

## Performance follow-up

No 2.0.0 performance figures are claimed. The [paired comparison plan](../../../bench/evaluation/2.0.0.md) covers the staged 1.1.0 baseline and public 2.0.0 artifacts. Publish future results against the measured checksums. Any implementation changes require a new release.
