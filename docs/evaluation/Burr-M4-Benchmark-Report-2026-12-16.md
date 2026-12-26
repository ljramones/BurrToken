# Burr tokenizer benchmarks on the M4 Max

The 16 December 2026 evaluation checks whether Burr can reduce the CPU time ExpressoInference spends encoding a prepared Llama 3.1 prompt while returning exactly the same token IDs. The release candidate and both Java 25 research modes passed the correctness checks. The tested Burr revision was `931112861eef`.

## Unscored timing diagnostics

Each entry is the median of five batch averages from one fresh process. The range in parentheses spans those five averages. The pilot tested the timing harness. Its observations cannot establish a speedup or a request p95.

| Implementation | 4,096 IDs, µs per request | 32,768 IDs, ms per request |
| --- | ---: | ---: |
| llama.cpp, CPU | 500.6 (495.3–520.2) | 4.750 (4.703–4.820) |
| Burr reference | 744.2 (738.1–783.1) | 5.199 (5.143–5.367) |
| Burr Java 25 scalar | 495.7 (490.5–496.2) | 3.473 (3.440–3.499) |
| Burr Java 25 Vector API | 509.9 (505.8–511.6) | 3.269 (3.182–3.338) |

After one verified request and eight warm-up batches, the harness measured an empty loop, a half batch and five full batches. Full batches contained 64 requests at 4K and eight at 32K. All returned arrays passed the ordered-ID check outside the timed interval. Empty-loop overhead was below 0.003% in every diagnostic. No overhead was subtracted.

The Java worker allocated 1,660,040 bytes per 4K reference request and 11,170,168 bytes per 32K reference request in the final diagnostic batches. Each research mode allocated 73,344 and 724,128 bytes respectively. These are thread allocation counts, which exclude retained tables and native memory. The four-lane vector classifier covered 99.84% of code points at 4K and 99.83% at 32K. This records the code path taken. Hardware instruction selection remains unverified.

### Packed research encoder, 17 December

`bench/evaluation/java25/PackedEncoder.java` is a new Java 25 encoder. It uses ideas from Gigatoken 0.11.0 and Hugging Face Tokenizers 1.0.0: piece starts as 64-bit masks, packed keys with IDs beside them, a table of recent pieces, and merge order packed with the merged ID. The code is Burr's own. `VectorPlanes.java` classifies the text with the Vector API when `jdk.incubator.vector` is present. Without it, the encoder uses plain 64-bit arithmetic.

Microseconds per request, median of five processes. The Mac was not reserved, so these are diagnostics and not scored results. Each process had eight times the usual warm-up, because Java was still compiling at the usual one.

| Encoder | 4K repeated | 4K new text | 32K repeated | 32K new text |
|---|---:|---:|---:|---:|
| Earlier Burr Vector API encoder | 540 | 418 | 3,634 | 3,413 |
| Packed, scalar path | 22 | 61 | 182 | 543 |
| Packed, Vector API path | 17 | 58 | 151 | 522 |
| Hugging Face 1.0.0 | 40 | 76 | 355 | 614 |
| Gigatoken 0.11.0 | 13 | 46 | 106 | 367 |

The vector kernel classifies a 14,233-byte prompt in 1.55 microseconds, against 5.14 for the scalar loop. It must stay in three short passes. As one loop it exceeded the compiler's inlining limit and took 5.44. A vector merge scan was slightly slower and a vector text copy gained at most 2%, so neither was kept.

Two changes to the lookup were also rejected on separate development documents. Finding pieces in batches before looking them up was 9 to 30% slower across three forms. Starting the table of recent pieces with the whole vocabulary matched an unfilled table of the same size within noise, and needed 8 MB per worker instead of 2 MB.

Both paths returned llama.cpp's IDs for the 2,660 pinned cases, the 124 planned cases, both prompts and the 1,152 new documents. `PackedParityTest` also compares them with the reference encoder on window edges, sampled Unicode characters and random text. It caught every planted bug that changes output. Two other planted changes altered no output. Design choices were tuned on separate local documents. The one exception is an early look at table sizes on the held-out set, which was then repeated on the separate documents. One worker holds about 3 MB after the tests. The vocabulary takes 18 MB, and each encoder currently builds its own copy.

## Correctness

The reference is the CPU vocabulary path in llama.cpp at `1579b0254527`. Each row reports one pass. The three Java modes repeated the checks after warming the same encoder.

| Check | Coverage | Result |
| --- | --- | --- |
| Pinned conformance suite | 2,660 encodes and 5,320 decodes per mode | All passed |
| Vocabulary | 128,256 entries per display mode, including end-of-generation flags | All passed |
| Additional ordered-ID checks | 119 snapshots from 23 sessions, three held-out Burr documents and two prompt components | 124 of 124 matched in every pass |
| Session isolation | Eight alternating snapshots from two sessions, plus reversed control policies on identical text | All matched |
| Original prompt ledgers | First 4,096 and 32,768 IDs, including the initial beginning-of-sequence token | All positions matched |
| Release streaming replay | 37,754 comparisons across both display modes | Zero failures or skipped required cases |

The three held-out documents were the Burr concept, design and roadmap. They test correctness only. The raw cases use literal marker text. Only a complete authorized end-of-turn marker permits special parsing. The beginning and ending token fixtures apply the model’s explicit roles.

On 17 December the original ExpressoInference tokenizer, JTokkit, tiktoken, Hugging Face Tokenizers and Gigatoken passed the same pinned, planned and prompt checks with the same vocabulary, plus 1,152 local documents. They have no scored timings yet. See the [adapters and their limits](../../bench/evaluation/external/README.md).

## Measurement method

The host was an Apple M4 Max with 16 physical cores and 128 GiB of memory running macOS 27.0.1, build 26A434. Java ran on native arm64 Temurin 25.0.4 with G1, a 512 MiB initial heap and a 2 GiB maximum heap. All timed Java modes resolved the incubating Vector API module. A separate scalar qualification ran without that module.

The [host procedure](Burr-M4-Benchmark-Process.md) requires the shared lock, five paused CI services, AC and High Power mode, a wake assertion, Time Machine disabled and idle, and the timing marker. Before each fresh process the controller waits 15 seconds, requests display sleep and runs the registered protocol v2 idle check. The limits are 20% of a core per process averaged over five seconds and a one-minute load average of 3.0.

One request starts with prepared text and ends with a complete caller-owned array of ordered IDs. The 32K request encodes the additional prefix and the short prefix separately, then joins them while omitting the second beginning token. The timer includes that assembly. Startup, model loading, file access and output checks occur outside the timer. The native input is UTF-8 and the Java input is a string. Each worker reuses one tokenizer within its process.

The [scoring controls](../../bench/evaluation/FORMAT.md) reproduced a synthetic 2.000× ratio and 1.000 µs saving in both orders. A preliminary one-block example was rejected by the scorer, which requires at least two blocks. The corrected controls used two blocks. Changed IDs, a missing case, altered digests, policy and profile changes, an incorrect definition, a substituted artifact and mixed comparison manifests were all detected.

## Scored comparisons

These results come from two windows on 17 December and are an exploratory screen. Each round ran four fresh processes in ABBA or BAAB order, and each process scored 48 batches after 16 warm-up batches. Times are medians per request. The change is the median paired difference as a share of the first implementation's time, and the range spans all rounds. Noise is the largest difference seen when Burr 0.1.0 was timed against itself under the same settings. A difference is called clear only if every round agrees on direction and the median exceeds that noise.

| Workload | First | Second | Times | Second against first | Range | Noise | Reading |
| --- | --- | --- | --- | ---: | ---: | ---: | --- |
| 4,096 IDs | llama.cpp | Burr 0.1.0 | 498 and 708 µs | 41.5% slower | 34.3–50.3% slower | 4.6% | Clear |
| 4,096 IDs | llama.cpp | Java 25 scalar | 498 and 514 µs | 3.3% slower | 2.5–3.5% slower | 4.9% | Too close to call |
| 4,096 IDs | llama.cpp | Java 25 vector | 499 and 520 µs | 4.2% slower | 3.4–5.3% slower | 4.9% | Too close to call |
| 32,768 IDs | llama.cpp | Burr 0.1.0 | 4.76 and 5.15 ms | 8.2% slower | 7.8–9.0% slower | 4.6% | Clear |
| 32,768 IDs | llama.cpp | Java 25 scalar | 4.76 and 3.35 ms | 29.7% faster | 28.7–30.2% faster | 1.6% | Clear |
| 32,768 IDs | llama.cpp | Java 25 vector | 4.74 and 3.45 ms | 27.3% faster | 26.1–28.5% faster | 1.6% | Clear |
| 4,096 IDs | Java 25 scalar | Java 25 vector | 513 and 517 µs | 0.9% slower | 0.7% faster to 1.5% slower | 4.4% | Too close to call |

The six llama.cpp comparisons have eight rounds each and the last row has twelve. Every round was valid. Burr 0.1.0 slowed from about 680 to 708 µs at 4K during its window, so the size of that gap is less certain than its direction.

Three comparisons remain unscored: Burr 0.1.0 against each Java 25 mode, and Java 25 scalar against vector at 32K. The first window ended after one round of them. The second window omitted the Burr 0.1.0 pairs for lack of time and dropped the 32K pair because one vector diagnostic batch took 4.03 ms against about 3.42 ms for the others. That 18.1% spread exceeded the 15% limit.

The pilots were reviewed automatically by rules fixed before each window opened. Their limits were chosen after the aborted 16 December pilots had been seen. The second window's comparison was chosen after the first window's partial results had been seen. Samples were never pooled across windows.

## Window log

Times use Toronto local time, UTC−05:00, on 16 December unless indicated otherwise.

| Window | Outcome |
| --- | --- |
| 18:08:25–19:23:28 | Qualification completed. A power interruption ended the reservation before timing. All five CI listeners returned. |
| 19:25:23–19:27:06 | A display wake at 19:25:51 invalidated the first scalar diagnostic. Its output was retained and excluded. All five listeners returned. |
| 19:30:22–19:34:53 | Spotlight prevented a clean idle sample in 12 attempts. No timed process launched. |
| 20:45:55–20:51:35 | The idle check exhausted 12 samples. Spotlight reached 107.9% of one core in the final sample. No timed process launched. |
| 20:53:41–21:20:07 | All eight diagnostics completed and supply the table above. Trackpad input woke the display at 21:18:45 during the A/A pilot, which ended the window. |
| 21:23:57–21:29:59 | Six diagnostics completed. The driver then rejected a 0 ns reading from the native empty loop, which is below the clock resolution. The check was corrected. |
| 22:44:34–22:47:18 | The display woke at 22:44:42 while settling and at 22:46:51 during the first diagnostic. No measurement was retained. |
| 23:20:39–23:33:48 | The idle check stopped on an unreadable `top` line after 14 processes. They were retained and excluded. The driver can now rerun the check for that error only. No later window needed it. |
| 23:41:06–03:36:14, ending 17 December | The pilot passed and all six llama.cpp comparisons completed. XProtect then kept the CPU busy for 12 samples, one round into the remaining comparisons. All five listeners returned. |
| 03:39:39–04:06:37, 17 December | `spotlightknowledged` used a full core and exhausted the idle check during the diagnostics. No scored process launched. |
| 05:05:50–06:18:42, 17 December | Java 25 scalar against vector completed at 4K. The pilot review dropped 32K. All five listeners returned. |

## Interpretation

The [commission](Burr-M4-Evaluation.md), [provenance requirements](Burr-M4-Evaluation-Addendum-01.md) and [reliability requirements](Burr-M4-Evaluation-Addendum-02.md) apply together. Pilot observations are excluded from scored comparisons. A repeated-prompt result applies only to that workload. There is no agreed minimum useful saving, p95 ceiling or memory ceiling. Adoption remains open pending an independent confirmation window.
