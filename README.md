# Burr

Burr is a standalone Java 25 library in development for encoding text into token IDs and decoding those IDs back into text. Its goal is for NNJava during training and ExpressoInference during inference to produce identical token IDs from the same prepared input, tokenizer definition, and encoding options.

## Build and verify

Run `./mvnw clean verify` with JDK 25 to build the runtime and run the JUnit 5 tests. Once Maven has cached the build dependencies, `./mvnw -o clean verify` repeats the build offline. The development build produces `target/burr-0.1.0.jar`. Java sources use four spaces and tests use names such as `TokenizerTest.java` under `src/test/java/`. The build has no configured formatter.

The candidate accepts caller-supplied Llama 3.1 tokenizer data, encodes text, decodes bytes and streams committed IDs. The 0.1.0 release candidate is staged locally. See the [Java API and usage example](qualification/scalar/README.md), [implementation status](docs/implementation/STATUS.md), [release evidence](qualification/releases/0.1.0/README.md) and [portable conformance suite](qualification/conformance/README.md).

## Java 25 performance

Burr targets competitive CPU tokenization with exact ordered IDs. Use primitive storage and bounded worker-owned scratch in hot paths. Keep a portable scalar path and isolate optional Vector API kernels. Verify the same inputs on both paths, including mixed Unicode, control policy changes and short tails. Record allocations, retained memory and which path actually ran. Require independent confirmation of workload benefits before adoption.

The [Java 25 comparison](docs/evaluation/Burr-M4-Benchmark-Process.md#java-25-comparison) evaluates the qualified reference, optimized scalar and vectorized encoders in `bench/evaluation/java25/`. Follow the shared host procedure for all evaluation work.

### M4 Max benchmark highlights

On 16 December 2026, the Java 25 reference, optimized scalar and Vector API encoders each passed 2,660 encode checks and 5,320 decode checks before and after warm-up. All three matched the native llama.cpp token order on the 4,096- and 32,768-ID prompts. See the [M4 Max benchmark report](docs/evaluation/Burr-M4-Benchmark-Report-2026-12-16.md) for coverage, timing and limitations.

## Project concept

Read the [current concept](docs/concept/Burr-Concept.md) or the [original draft 0.1 PDF](docs/concept/Burr-Concept.pdf).

## Project design

The design proposal (0.1, 16 December 2026) describes Burr’s architecture, its encoding and decoding contracts, and how ExpressoInference would adopt it as the first consumer. Read it in [Markdown](docs/design/Burr-Design.md) or [PDF](docs/design/Burr-Design.pdf).

## Project roadmap

The roadmap (proposal 0.1, 16 December 2026) sets out the milestones for releasing Burr and the checks ExpressoInference must pass before entering phase 5b-1. Read the [current roadmap](docs/roadmap/Burr-Roadmap.md), the [original proposal PDF](docs/roadmap/Burr-Roadmap.pdf), or the [EI Phase 5x handoff](docs/roadmap/EI-5x-handoff.md).
