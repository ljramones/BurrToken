# Burr X8 and X9 architectural review

**17 December 2026 · Apple silicon · Java 25 · Independent, untimed investigation**

## 1. Decision

**Keep the production path for tonight. Advance only X8a to an isolated timing screen.** On 600 new 4K development documents through public `Tokenizer.encode`, 1,350,204 successful short-cache lookups returned one ID. That is **93.46% of short hits and 70.20% of all pieces**. In both scalar and vector C2 loops the baseline still writes three integers on this path. X8a writes one and also bypasses two field extractions and the second output range guard.

**Strongest contrary evidence.** The two skipped stores target adjacent scratch that later pieces often overwrite. Baseline usually falls through its extended-payload branch. X8a redirects the common case in the repeated inner loop and runs a second count test on multi-ID hits. It leaves key loads, probing, text preparation, cache construction and the owned result copy in place. An earlier raw-ID experiment gave no clear gain. The generated code justifies a test. It gives no estimate of elapsed savings.

| Experiment | Disposition | Evidence that decides the next step |
| --- | --- | --- |
| X8a, early return for an exact one-ID hit | **Ready for isolated timing** | All checks passed. Up to 4,500.68 fewer logical scratch writes per primary request on this input mix. Test end-to-end latency against identical-build noise and confirm in a second window. |
| X9, one checked home-slot range | **Discard** | All checks passed. Both final loops add a sign test and an unsigned guard while retaining all three table bounds checks. Reconsider only if another compiler demonstrably folds the redundant guards. |
| Production adoption | **Inconclusive** | No independent timing window was allocated. Latency, p95, bandwidth, branch misses, memory and allocation deltas remain unknown. |

### Scope of the evidence

The commission identifies the host as an M4 Max with 128 GB. The session confirmed arm64 and macOS 27.0.1. A sandboxed hardware query could not independently confirm the chip model and RAM. The JVM reported Eclipse Adoptium Temurin OpenJDK 64-Bit Server VM `25.0.4+7-LTS`, BSD aarch64. All code and results stayed local. There was no release, qualification run or performance benchmark.

The reference is Burr `feature/packed-encoder` at **`9db49c2af1a5163e83aca244e838001726adad83`**, tree `4ad10b4ddeca84bb6bb60549179c01a68d40df0b`. A private Git archive of the committed object supplied five separately extracted directories. The offline audit rebuilt the Git tree hash from the pristine files and modes, checked all 84 archived files and verified no symlinks, hard links or shared repository metadata. Both independent patches apply cleanly to the pristine export. Neither contains the other.

The relevant source root is `src/main/java/org/dynamisengine/burr/`. The feature library declares `0.2.0-SNAPSHOT`. All ten production sources compiled offline with installed `javac -proc:none --release 25 --add-modules jdk.incubator.vector -encoding UTF-8`. Only notices and licenses accompany the sources as main resources. No Maven invocation, shared build cache, research class, staged 0.1.0 JAR or native tokenizer was on the implementation classpath.

| Class directory under `$LAB/builds/` | Purpose | SHA-256 of `PackedEncoder.class` |
| --- | --- | --- |
| `baseline` | Pristine reference, baseline code generation | `6b302cc1d56d7cdfd20b18d1c281361a3abd3f51f2c6df447f06191264dc3d59` |
| `counter` | Diagnostics only | `33e910e818894a59b2031e455036ca1a6eec8d182aa0efdfa7c4344bba5ecbf0` |
| `x8a` | Early return only | `ed0665349b2c3951cb73cdaf6ecaab039fc34bf252b493c7bcd877d58de1cb5f` |
| `x9` | Check index only | `691e9e821a947b7f6325317f07b9165387cf156f0606e5e3d851db2b42fa0731` |
| `bad` | Disposable wrong-ID control | `22329e0e4a39dfc1745f37051b1fc9a9c004f2b41379069ee783f930ef644391` |

The four unchanged classes had SHA-256 prefixes `e0ef250fda47bd3a` for `Tokenizer`, `c22bd3ab2991e57e` for `TokenEncoder`, `a06654c525dc3fd8` for `WordTable` and `4956ee3545175101` for `VectorPlanes`. Each process checked the selected code source and `encoderPath()`. Local class-load records and per-run hash manifests identify the actual libraries, helpers and clean baseline used in the separate comparison loader. The six compiler-diagnostic JVMs used only their assigned library and the harness on the application classpath. The scalar processes omitted the incubator module and never loaded `VectorPlanes`. Vector processes resolved it and compiled its classification methods.

## 2. What a short hit does

`Tokenizer.java` 121–129 and 155–185 create a fresh packed encoder per default call, with 16 to 8,192 short slots chosen by character length. `TokenEncoder.java` 19–30 retains 65,536 short slots and a private long cache per owner. `begin` resets the output cursor. `clear` wipes recent keys and releases text and result buffers. A supplied `WordTable` has its own lifetime. The optional experiment used `newWordTable(2)`, one owner per cell and no contention. Its acquire, claim and release operations are unchanged.

`PackedEncoder.java` 104–155, 242–356 and 734–739 implement the following sequence.

1. Append requested controls. Convert ordinary text to padded input, reserve output, classify bytes and enumerate boundaries. A slow boundary goes through `pieceEnd`. A piece over 15 bytes goes to a separate path.
2. Mask two little-endian words and put the byte length in the high byte of the second. Hash both words. Compare the complete key at the home slot and, on mismatch, the partner four longs away. The hash alone never confirms identity.
3. A private hit reads the first packed payload. On a private miss an optional short shared hit copies the slot into private storage and uses the same emitter. A static vocabulary hit after those misses writes one ID directly. Otherwise the merge routine writes its exact result. At most six IDs are promoted. The placement rule protects a resident in its own home and can replace the partner.
4. For 16–31 bytes an optional shared table can return an exact-length copy. The remaining long path tries static vocabulary, then an available private long cache, then merging. None uses the short emitter.

Section 4.2 of `Burr-tuetoken-Review.md` and `Burr-Packed-Encoder.md` lines 150–195 identify a 6.6 µs lookup/write estimate. In the earlier `sq/micro2/src/Stages.java` lines 7–11, stage 5 invokes `planesOnly` before `pieces`, which performs classification itself. Subtraction across those truncated loops cannot isolate the contribution of emission. Earlier `sq/v/copy/PackedEncoder.java` lines 248–283 read the fourth long even on a single, used two raw 32-bit fields plus 17-bit packing, always wrote three initial slots and cached at most five IDs. The selection and branch trials changed probing or merge selection. The saved prototype inlining log also concerned different code. No inspected trial kept the six-ID representation and exited after the first store. There is no isolated evidence that a second representation is worth pursuing.

## 3. X8 findings from counted work

### Inputs, histories and denominators

The count build attached plain per-worker counters to a thread-local object. There were no atomic counters or per-piece logging. A snapshot followed each cell. Each policy and route got a fresh, single-worker JVM. Each depth and input type got fresh owners and tables, an uncounted warm prefix, then a counter reset that retained only that cell's intended history. Every warm and counted return was compared ID by ID with an unmodified library in a separate class loader. Counter, baseline, X8a, X9 and negative-control classes were built into separate directories.

Cell names use **D** for public default, **R** for retained `newEncoder()` and **W** for retained with the optional word table. **N** denotes new development documents and **P** a repeating development proxy. **4** and **32** denote byte-matched 4K and 32K workload families. Actual token counts vary. The six independent streams were `ds/dv`, `ks/kv` and `ws/wv` for scalar/vector respectively. **Each numeric row reports one route. The other route separately produced the identical row.** All non-route counters matched field by field. No rows sum scalar and vector runs.

The development corpus used seed 777, half Markdown and half Java, cut on UTF-8 boundaries. Its builder rejected files sharing over a tenth of substantial lines with the prior set. Within a new cell, each document was encoded once by each implementation. Source files and text can recur across depths or boundaries. This is a development sample with no guarantee of file-level independence. The 4K and 32K counted file SHA-256 prefixes are `5313cd306944ee66` and `7e017218fbb305b5`. No sealed qualification inputs were used for counts.

All requests used `EncodeOptions.RAW` with BOS on and special parsing off. D4P uses the first new 4K document. D32P uses a UTF-8-aligned 101,286-byte prefix of the first 32K document followed by the same 4K document, encoded separately with the second BOS removed in the joined array. These proxies exercise assembly and repetition. They give no evidence about the distribution of real repeat prompts. The actual archived prompt assemblies were checked separately.

| Cell | Warm | Requests | Calls = BOS | UTF-8 bytes | Pieces | Copied IDs | Joined writes | Final IDs |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 64 | 600 | 600 | 8,539,800 | 1,923,246 | 2,217,804 | 0 | 2,217,804 |
| D4P | 8 | 64 | 64 | 910,912 | 213,824 | 250,752 | 0 | 250,752 |
| D32N | 16 | 64 | 64 | 7,393,216 | 1,666,382 | 1,924,335 | 0 | 1,924,335 |
| D32P | 8 | 16 | 32 | 1,848,304 | 463,552 | 524,784 | 524,768 | 524,768 |

The request, byte, piece and ID totals in this table also apply to R and W. Warm counts are requests excluded from all remaining totals. One caller-owned library copy occurs per call. For D32P, 32 copies deliver 524,784 IDs. Omitting 16 second BOS positions leaves 524,768 joined IDs. Joined writes count logical final positions. The harness allocates the joined array with `Arrays.copyOf` and fills its suffix with `arraycopy`.

### Successful short emission

**H counts calls to `emit` after verified short hits**, including direct short shared hits. A later private reuse of a promoted entry counts only at its current resolution. The denominator for H1/pieces includes every short and long piece and excludes separately inserted controls. No emitter hit had zero or more than six IDs.

| Cell | H | H1 | H2 | H3 | H4 | H5 | H6 | H1/H | H1/pieces |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 1,444,703 | 1,350,204 | 76,573 | 13,484 | 3,408 | 1,007 | 27 | 93.46% | 70.20% |
| D4P | 180,160 | 157,120 | 21,952 | 960 | 128 | 0 | 0 | 87.21% | 73.48% |
| D32N | 1,411,074 | 1,316,994 | 75,779 | 13,652 | 3,557 | 1,070 | 22 | 93.33% | 79.03% |
| D32P | 416,704 | 388,272 | 23,520 | 4,160 | 736 | 0 | 16 | 93.18% | 83.76% |
| R4N | 1,826,121 | 1,692,461 | 109,098 | 18,777 | 4,528 | 1,217 | 40 | 92.68% | 88.00% |
| R4P | 209,984 | 183,360 | 25,344 | 1,088 | 192 | 0 | 0 | 87.32% | 85.75% |
| R32N | 1,587,554 | 1,470,266 | 95,176 | 16,769 | 4,143 | 1,174 | 26 | 92.61% | 88.23% |
| R32P | 452,352 | 414,432 | 31,088 | 5,712 | 1,056 | 32 | 32 | 91.62% | 89.40% |
| W4N | 1,837,985 | 1,701,576 | 111,347 | 19,181 | 4,602 | 1,238 | 41 | 92.58% | 88.47% |
| W4P | 209,984 | 183,360 | 25,344 | 1,088 | 192 | 0 | 0 | 87.32% | 85.75% |
| W32N | 1,596,328 | 1,477,107 | 96,755 | 17,067 | 4,189 | 1,184 | 26 | 92.53% | 88.64% |
| W32P | 452,352 | 414,432 | 31,088 | 5,712 | 1,056 | 32 | 32 | 91.62% | 89.40% |

D4N is the primary case. Of its 1,444,703 private hits, 1,350,204 had been promoted from static lookup and 94,499 from merging. Adding immediate static successes to the definition of successful lookup gives 1,721,558 singles out of 1,816,057 short lookup successes, or 94.80%. Those 371,354 immediate successes already write one ID. They contribute **zero** to the X8a opportunity. Repeat text also changes the branch mix. D4P had more hits per piece but a smaller single-ID share.

### Final resolution and attempts

For each row, home attempts minus home hits equal partner attempts. Partner attempts minus partner hits equal private misses. After optional shared lookup, static attempts minus static hits equal short merge calls. Only the hit columns and merges count as resolutions.

| Cell | Home probes | Home hits | Partner probes | Partner hits | Private misses | Shared try / hit | Static try / hit | Merge |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 1,891,229 | 1,342,544 | 548,685 | 102,159 | 446,526 | 0 / 0 | 446,526 / 371,354 | 75,172 |
| D4P | 209,984 | 174,272 | 35,712 | 5,888 | 29,824 | 0 / 0 | 29,824 / 26,240 | 3,584 |
| D32N | 1,638,146 | 1,309,276 | 328,870 | 101,798 | 227,072 | 0 / 0 | 227,072 / 174,739 | 52,333 |
| D32P | 452,352 | 400,112 | 52,240 | 16,592 | 35,648 | 0 / 0 | 35,648 / 26,160 | 9,488 |
| R4N | 1,891,229 | 1,728,990 | 162,239 | 97,131 | 65,108 | 0 / 0 | 65,108 / 29,097 | 36,011 |
| R4P | 209,984 | 207,808 | 2,176 | 2,176 | 0 | 0 / 0 | 0 / 0 | 0 |
| R32N | 1,638,146 | 1,495,645 | 142,501 | 91,909 | 50,592 | 0 / 0 | 50,592 / 21,467 | 29,125 |
| R32P | 452,352 | 445,952 | 6,400 | 6,400 | 0 | 0 / 0 | 0 / 0 | 0 |
| W4N | 1,891,229 | 1,728,990 | 162,239 | 97,131 | 65,108 | 65,108 / 11,864 | 53,244 / 19,982 | 33,262 |
| W4P | 209,984 | 207,808 | 2,176 | 2,176 | 0 | 0 / 0 | 0 / 0 | 0 |
| W32N | 1,638,146 | 1,495,645 | 142,501 | 91,909 | 50,592 | 50,592 / 8,774 | 41,818 / 14,626 | 27,192 |
| W32P | 452,352 | 445,952 | 6,400 | 6,400 | 0 | 0 / 0 | 0 / 0 | 0 |

Long pieces use the following sequence. “Middle” denotes the shared 16–31-byte table. Private attempts require enabled long storage and a static miss. The last two columns include **both** short and long merging. Steps count actual neighbor contractions, excluding stale heap entries and attempted rank lookups.

| Cell | ≥16 B | Middle try / hit | Static try / hit | Private try / hit | Long merge | All merges | Steps |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 32,017 | 0 / 0 | 32,017 / 7,325 | 0 / 0 | 24,692 | 99,864 | 902,327 |
| D4P | 3,840 | 0 / 0 | 3,840 / 0 | 0 / 0 | 3,840 | 7,424 | 71,808 |
| D32N | 28,236 | 0 / 0 | 28,236 / 6,308 | 0 / 0 | 21,928 | 74,261 | 723,168 |
| D32P | 11,200 | 0 / 0 | 11,200 / 5,120 | 0 / 0 | 6,080 | 15,568 | 152,752 |
| R4N | 32,017 | 0 / 0 | 32,017 / 7,325 | 24,692 / 13,921 | 10,771 | 46,782 | 446,222 |
| R4P | 3,840 | 0 / 0 | 3,840 / 0 | 3,840 / 3,840 | 0 | 0 | 0 |
| R32N | 28,236 | 0 / 0 | 28,236 / 6,308 | 21,928 / 13,049 | 8,879 | 38,004 | 362,855 |
| R32P | 11,200 | 0 / 0 | 11,200 / 5,120 | 6,080 / 5,952 | 128 | 128 | 2,128 |
| W4N | 32,017 | 28,525 / 14,539 | 17,478 / 699 | 16,779 / 7,099 | 9,680 | 42,942 | 412,564 |
| W4P | 3,840 | 3,840 / 3,840 | 0 / 0 | 0 / 0 | 0 | 0 | 0 |
| W32N | 28,236 | 25,119 / 12,190 | 16,046 / 422 | 15,624 / 7,371 | 8,253 | 35,445 | 341,683 |
| W32P | 11,200 | 11,184 / 11,184 | 16 / 16 | 0 / 0 | 0 | 0 | 0 |

For D4N, 1,342,544 home + 102,159 partner + 371,354 short static + 75,172 short merges = 1,891,229 short pieces. The 7,325 long static and 24,692 long merges bring the sum to **1,923,246 pieces**. The 99,864 merge calls consumed 1,178,221 input bytes and returned 170,677 + 105,217 IDs. The difference is **902,327 merge steps**, equal to the direct counter. Every row passed both identities. W4N had 11,864 short shared hits and 53,244 shared misses. Its 14,539 middle hits never enter `emit`.

### Write accounting

The source at `PackedEncoder.emit` 259–271 writes three elements for counts 1–3 and six for 4–6. The counter increments by three at each group of stores. A separate histogram calculation verified that sum. For Hk hits of length k, useful IDs = Σ kHk, extra writes = 2H1 + H2 + 2H4 + H5 and X8a's ceiling = 2H1. Other paths write the exact result length into output. “All scratch” includes those paths and control writes. It excludes cache population, internal merge scratch, zeroing, growth copies, caller-owned results and external assembly.

| Cell | Useful hit IDs | Emit writes | Extra | 2H1 | All scratch | With X8a | Saved | Flip |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 1,562,631 | 4,347,435 | 2,784,804 | 2,700,408 | 5,002,608 | 2,302,200 | 53.98% | 11.37% |
| D4P | 204,416 | 540,864 | 336,448 | 314,240 | 587,200 | 272,960 | 53.51% | 23.87% |
| D32N | 1,529,218 | 4,247,169 | 2,717,951 | 2,633,988 | 4,642,286 | 2,008,298 | 56.74% | 11.52% |
| D32P | 450,832 | 1,252,368 | 801,536 | 776,544 | 1,326,320 | 549,776 | 58.55% | 12.37% |
| R4N | 1,991,425 | 5,495,718 | 3,504,293 | 3,384,922 | 5,722,097 | 2,337,175 | 59.16% | 12.61% |
| R4P | 238,080 | 630,528 | 392,448 | 366,720 | 643,200 | 276,480 | 57.01% | 23.71% |
| R32N | 1,733,523 | 4,778,691 | 3,045,168 | 2,940,532 | 4,969,503 | 2,028,971 | 59.17% | 12.67% |
| R32P | 498,320 | 1,360,416 | 862,096 | 828,864 | 1,386,880 | 558,016 | 59.76% | 14.74% |
| W4N | 2,006,657 | 5,531,598 | 3,524,941 | 3,403,152 | 5,742,745 | 2,339,593 | 59.26% | 12.77% |
| W4P | 238,080 | 630,528 | 392,448 | 366,720 | 643,200 | 276,480 | 57.01% | 23.71% |
| W32N | 1,744,650 | 4,805,181 | 3,060,531 | 2,954,214 | 4,984,866 | 2,030,652 | 59.26% | 12.79% |
| W32P | 498,320 | 1,360,416 | 862,096 | 828,864 | 1,386,880 | 558,016 | 59.76% | 14.74% |

“With X8a” subtracts 2H1 from the observed baseline count. “Saved” uses all scratch writes as denominator. “Flip” is the fraction of adjacent hit outcomes that switch between one and many, across calls within the cell. It skips non-hits and cannot predict mispredictions at any one machine branch.

D4N's 1,562,631 useful hit IDs + 371,354 short static + 170,677 short merge + 7,325 long static + 105,217 long merge + 600 BOS = **2,217,804 copied IDs**. The same computation with 4,347,435 hit writes yields **5,002,608 scratch writes**. X8a would take hit writes down to 1,647,027 and reduce excess writes from 2,784,804 to 84,396. This removes 96.97% of the excess. The original 600 owned copies still have to deliver every ID.

The primary source histogram below shows why longer results matter even though `emit` caps its payload at six.

| Source | 1 | 2 | 3 | 4 | 5 | 6 | ≥7 | Useful IDs | Writes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Home | 1,257,900 | 68,341 | 12,135 | 3,204 | 941 | 23 | 0 | 1,448,646 | 4,040,136 |
| Partner | 92,304 | 8,232 | 1,349 | 204 | 66 | 4 | 0 | 113,985 | 307,299 |
| Short shared | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| Short static | 371,354 | 0 | 0 | 0 | 0 | 0 | 0 | 371,354 | 371,354 |
| Short merge | 0 | 59,108 | 12,755 | 2,627 | 517 | 53 | 112 | 170,677 | 170,677 |
| Middle shared | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| Long static | 7,325 | 0 | 0 | 0 | 0 | 0 | 0 | 7,325 | 7,325 |
| Long private | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| Long merge | 0 | 4,249 | 6,725 | 5,182 | 3,578 | 2,136 | 2,822 | 105,217 | 105,217 |

The 112 short merge results of seven or more IDs explain the gap between 446,526 private misses and 446,414 inserts. The full per-source hit distributions, collisions and growth counts appear in section 7.

### X8a change and safety argument

```text
Baseline                                 X8a
write low 20 bits at cursor              write low 20 bits at cursor
write fields 2 and 3                     count = first word >>> 60
count = first word >>> 60                if count == 1 return cursor + 1
                                         write fields 2 and 3
if count > 3 write fields 4 through 6    if count > 3 write fields 4 through 6
return cursor + count                    return cursor + count
```

Only the initialized prefix below the cursor is observable through the public API. On a single, the same low 20 bits are stored and the same next cursor is returned. Values beyond that cursor can differ. Every following writer initializes each position it adds to the prefix before publishing or reading those IDs. Promotion copies only its own true count. `room` reserves the ordinary byte bound plus eight slots. Growth may copy a stale tail, but does not increase the logical size. `result` copies exactly `size` into an independent array. Malformed input discards the partial result and delegates to the reference path. The next `begin` resets size. `clear` still drops buffers. Multi-ID hits, mask widths, four-long slot size, capacity, replacement, controls and cache lifetimes are unchanged. The patch adds no references or sharing. This argument concerns public results and ownership. It makes no secure-erasure promise for unused private scratch.

## 4. X9 findings from generated code

### Method and limits

Six fresh, uninstrumented JVMs ran a bounded, single-worker workload. Each made 4,800 4K requests, 1,200 per combination of default or retained and new or repeat. The loop cycled through the 600 development documents and the fixed repeat input. It interspersed 150 public 32K document requests and 75 two-call retained 32K repeats. This mixed compilation profile covers 5,025 requests and 5,100 calls per JVM. The separate policy runs establish how often each kind of hit occurs. No timing or per-PC sampling was done. All six length-framed ordered output streams had SHA-256 `c03058b894a005867b6775e1289861748b21cbcaad4a5385201aaa7b9467c1c5`.

All ran with `-Xms256m -Xmx1g -XX:+UseG1GC -XX:-UsePerfData`, private home, scratch and error paths and class-load logging. Only the vector configuration used `--add-modules jdk.incubator.vector`. Tiered compilation, optimization thresholds and inlining policy were left at defaults. Compiler runs added `-XX:+UnlockDiagnosticVMOptions -XX:+PrintCompilation -XX:+PrintInlining -XX:+LogCompilation`, a per-run `-XX:LogFile` and scoped `-XX:CompileCommand=print,org.dynamisengine.burr.PackedEncoder::pieces` and equivalent selectors for the relevant helpers. There were no exclusions or forced inlines.

HotSpot reported that `hsdis` could not load. The installed LLVM disassembler decoded the logged `[MachCode]` bytes offline. `tools/decode.py` extracted each main-code interval, preserved the original addresses in AArch64 object sections and checked continuity, every decoded 32-bit word against the original little-endian bytes and complete range coverage. No extracted code ran. Offsets below are hexadecimal from the start of **main code**, as in `logs/<run>/<class>.<method>.asm`. Machine claims refer to the final normal-entry C2 versions in these processes. They identify the path a matching hit takes. Cycle counts, time spent in each compiled version and behavior under a different profile remain unknown.

### Compilation history

Compile IDs are process-local. “OSR” means on-stack replacement. The two earlier normal versions in each arrow chain became non-entrant after `unstable_if` uncommon traps. The final versions remained entrant at log close. The byte column is the main-code interval of `pieces` including cold paths and padding.

| Run | Arm and route | `pieces` OSR, level 4 | `pieces` normal, level 4 | Bytes | `piece` normal, level 4 | `emit` | `newPiece` final | `load` final |
| --- | --- | --- | --- | ---: | --- | ---: | ---: | ---: |
| `bs` | Base scalar | 825 | 844 → 876 → 930 | 5,064 | 777 → 864 → 929 | 776 | 823 | 925 |
| `bv` | Base vector | 1792 | 1808 → 1846 → 1912 | 5,104 | 1745 → 1847 → 1911 | 1843 | 1790 | 1906 |
| `as` | X8a scalar | 836 | 853 → 877 → 939 | 5,112 | 782 → 876 → 938 | 784 | 833 | 934 |
| `av` | X8a vector | 1817, 1841 | 1854 → 1878 → 1946 | 5,216 | 1791 → 1881 → 1944 | 1785 | 1816 | 1943 |
| `rs` | X9 scalar | 821 | 838 → 867 → 933 | 5,536 | 772 → 866 → 932 | 774 | 824 | 928 |
| `rv` | X9 vector | 1797, 1820 | 1845 → 1864 → 1927 | 5,544 | 1758 → 1865 → 1926 | 1756 | 1798 | 1924 |

The `bv/hotspot.log` runtime trap entries for 1808 and 1846 point to `piece` bytecode 146 and 116, the partner and home high-key branches. The accompanying `make_not_entrant` records distinguish actual invalidation from guards merely present in generated code. `life.tsv` records the C1 transitions and other versions as well, including superseded `newPiece` 1766 and `load` 1862 in `bv`.

**Where to look.** The public default `Tokenizer.encode` 1915 and retained `TokenEncoder.encode` 1917 were level 3 in `bv`. The common `Tokenizer.encode` overload was 1877. String `append` 1880 remained level 3 and called `load`, `room` and `pieces` at +00c4, +0144 and +0194. In all six final `pieces` compilation tasks, HotSpot inlined `piece`, `hash` and `emit` at each of three sites. The single-piece boundary path, first window piece and remaining window pieces have separate generated code. `inline.tsv` records these decisions from the matching XML tasks. No patch gained or lost an inline at these sites.

### Baseline vector, `PackedEncoder.pieces` 1912

Follow the remaining-pieces loop from +0694, through the successful probe, back to +0600 and then +0664. This order matters because the machine blocks are laid out out of execution order.

| Location | Executed work and interpretation |
| --- | --- |
| +03a0–03b4, before the windows | Input length minus seven in `w17`, a negative-bound guard, and output length in `w1`. The array length loads also supply implicit null checks. These lengths are reused. Capacity growth is a separate operation in `room`. |
| +0694–06b8 | `rbit` and `clz` find the boundary. Subtract start, branch to long processing for length >15, sign-extend with `sxtw`, scale the mask index and compare start unsigned against the prepared bound. |
| +06bc–0728 | Materialize mask-table addresses. Reload input from the stack. Two plain 64-bit loads at +06e4 and +0720 read the padded byte array at start and start+8. An unsigned length-versus-16 mask-index guard survives at +06e8/06ec as does the second input range guard at +0714/0718. Mask loads +070c/+071c, two ANDs and `orr … lsl #56` make the key. No VarHandle call remains on this path. |
| +072c–0760 | Rotate high right 35, XOR low, materialize `0x9e3779b97f4a7c15` and multiply. Reload the shift and recent-array reference at +0748/074c, shift unsigned, scale by four longs and form the address with a sign-extended index scaled by eight. The length load +075c is also an implicit null check. |
| +0764–078c | Unsigned bounds checks for slot and slot+1 at +0764/0768 and +077c/0780. Loads +076c/+0784 and 64-bit compares +0770/+0788 check actual key equality. A full home match jumps to +0600. A low mismatch skips the high load. |
| +0790–07a8, +05e4–05f8 | Only after home mismatch, XOR the slot with 4, form the partner address and check the two indexes and key words. A full partner match rejoins +0600. A double miss calls `newPiece` at +07d4. The long branch calls `longPiece` at +0824. |
| +0600–0634 | Compute slot+2 and guard at +0608/060c. Load packed payload +0610. Extract three 20-bit fields with masks and shifts 20 and 40. Guard the cursor at +0624/0628, reload output and store the first ID at +0634. |
| +0638–0660 | Compute cursor+5, shift the payload right 60 for count and compare the upper index with output length at +0644/0648. Two more `str` instructions at +064c/+0654 execute even for one ID. Compare with 3 and branch only for extended payloads. Add the actual count at +0660. |
| +0920–094c | Only counts 4–6 take the fourth-long bounds check and payload load. A single store plus a paired store write three more elements, then jump to +0660. |
| +0664–0690 | Clear the lowest remaining bit, poll and either finish the window or spill input and output references at +068c/+0690. Reloads at +06d8 and +062c survive. These stack operations are distinct from ID stores. |

The unsigned branches to cold blocks are real checks. The corresponding slow calls at +0b3c, +0b6c and +0ba0 are annotated `laload`, `laload` and `iastore` failures. A valid home hit skips those calls, partner work, merging and allocation. The baseline also writes all three positions at +0354/036c/0374 and +05a0/05b8/05c0 in the other two sites. The scalar `bs` 930 loop likewise loads both input words (+06b4/06f0), guards the table (+0738/0750/05dc), uses partner XOR +0760, stores at +0604/061c/0624 and advances at +0630.

**Why the standalone emitter can mislead.** In `bv` 1843, +0050 and +0060 are `str` and `stp`, two instructions writing three elements. `piece` 1911 instead shows three stores at +016c/0184/018c. The inlined loop above also has three. Element counts alone cannot determine instruction counts, memory transactions or time.

### Other work that remains

- In `bv` 1912, `VectorPlanes.fill` inlines. Calls to `flags`, `trade` and `join` remain at +016c/0184/019c. The compilation task cites an already compiled medium method for flags and excessive size for the others. `starts` and `pieceEnd` were too large at +0450/+0218. `newPiece` was already a compiled medium method and `longPiece` was too large. In scalar `bs` 930, `PackedEncoder.fill` remains a call at +0168 to the scalar path, with final level-4 fill 835.
- The vector path uses real SIMD. `flags` 1845 +00ac–00c4 and +0150–016c use 16-byte shifts, masks and `tbl` lookups. `trade` 1927 +0158–01c4 and `join` 1854 +006c–00a0 also contain vector shifts and shuffles. No complete scalarization is evident in these sequences. Scalar key arithmetic is intentional. This does not establish a speed advantage or prove the treatment of every vector expression.
- The static short probe is on the private-miss path. `newPiece` 1790 +0094–010c includes the empty test, key comparisons and four-long advance. It calls `merge` at +0178 on failure. `Vocabulary.shortPiece` 1767 +0070–00e4 provides the standalone comparison.
- Allocation and copying remain around the loop. `Tokenizer.encode` 1915 +0440/+057c shows constructor and slow allocation sites. `load` 1906 +0064 includes the ISO-8859-1 conversion call and +0a4c an array allocation slow path. `pieces` 1912 +0ee0 is the planes growth slow path. `room` 1937 +0048–0070 checks arithmetic and capacity, +0118/+01c0 are copy stubs and +01f0 an array allocation path. `result` 1881 +00d0 calls `Arrays.copyOf`. Slow-path presence gives no allocation rate.

### X8a against X9

**X8a.** At `av` 1946, input loads +06a0/+06dc, home guards +0724/+073c, partner XOR +0598 and payload guard +0758 remain. A partner success at +05c8 joins the home success at +074c. Here is the single-ID route, with register names shortened only in the comments.

```text
075c  ldr x5, [x21, #0x20]     packed payload
0760  and w3, w5, #0xfffff     first ID
0764  lsr x13, x5, #60         count
0768  cmp w20, w2              cursor versus output length
076c  b.hs @0be0               cold failure
0770–0778                      reload, address and narrow
077c  str w3, [x22, #0x10]     only ID store on a single
0780  add w4, w20, #1          next cursor
0784  cmp w13, #1
0788  b.eq @0620               back to mask handling on a single
```

Only multi-ID results reach the shifts and masks at +078c–079c, the cursor+5 guard +07a0/07a4, the `stp` at +07a8 and the count>3 branch at +07b0. The other sites use the opposite branch polarity, falling through on one ID at +0350 and +057c. Scalar `as` 939 likewise takes +0748 after one store +0738, bypassing +074c–0770. The baseline and X8a have one count test on a single. X8a adds a count test on the 94,499 primary multi-ID hits, while skipping one output guard on 1,350,204 singles. Code grew by 112 vector and 48 scalar main-code bytes. These tradeoffs are why a controlled comparison is necessary.

**X9.** The independent change in `piece` adds `slot = java.util.Objects.checkIndex(slot, recent.length - 2)`. The table has `4 << recentBits` longs and the index is a slot number shifted by two. Consequently the last valid home starts at length−4, the partner flip stays in bounds and a valid home passes the new check. The intent was to establish the bounds of slot through slot+2 before the home loads. It uses ordinary Java safety checks and leaves the partner and exceptional paths guarded.

In `rv` 1927, +075c subtracts two, +0764 tests the sign and +0768/076c checks slot against the reduced bound. The original checks remain at +0774/0778, +078c/0790 and +0608/060c. Partner XOR +07a0 and stores +0634/064c/0654 remain. In `rs` 933 the new tests are +0754 and +0758/075c, followed by the old guards +0764/0768, +077c/0780 and +05f8/05fc. The intrinsic avoided a Java helper call but did not remove any targeted check. Main code grew by 440 vector and 472 scalar bytes. **Discard this source change** on the observed JDK. It provides no demonstrated range-check simplification.

## 5. Correctness and scope of assurance

The profile was Llama 3.1 8B Instruct Q4_K_M. The local definition was checked by digest and `Tokenizer.prepare` required the public profile identity. The archived pinned rows match `qualification/t0/oracle-receipt.json`. Existing planned, prompt and document expectations came from the earlier development evidence replica. They were hashed and replayed read-only. No new llama.cpp process or model conversion ran.

| Identity | Recorded value |
| --- | --- |
| llama.cpp revision | `1579b02545274244eb159d204218d8dfab37baf0` |
| Checkpoint SHA-256 from matching receipts | `667b0c1932bc6ffc593ed1d03f895bf2dc8dc6df21db3042284a6f4416b06a29` |
| Definition SHA-256 | `d4b6fbfa3f2273b96f23eec8e449afa58885e73def20d85442d86d564bddfd2c` |
| Prepared tokenizer | `burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3` |
| Pinned rows SHA-256 | `31999faaa9ec3335ccf08dc7a710fd5a95282ecd9b81e182dbbf471eb315bde9` |

**Exact result.** Baseline, X8a and X9 each passed the following archived comparisons separately on scalar and vector, each with default, retained and shared ownership.

| Per build, route and policy | Cases | What was compared |
| --- | ---: | --- |
| Pinned | 2,660 | All ordered encode IDs and lengths with the recorded BOS and special settings |
| Planned | 124 | 115 raw, 4 BOS, 3 control, 1 BOS + EOS, 1 EOS. The driver appended requested EOS outside the library. Each named expectation was consumed once. |
| Prompt assemblies | 2 | 4K short alone and 32K extra then short with second BOS removed. All 4,096 and 32,768 positions matched their ordered ledgers. |
| Archived documents | 1,152 | 256 warm + 768 scored at 4K and 32 warm + 96 scored at 32K. All expected records consumed. |
| Total | **3,938** | **3,939** library calls because the longer assembly uses two. Each build and route made 11,817 calls over the three policies. |

Each candidate also matched a clean copy on 2,592 development calls per route including warm-up, repeats and both segments. A separate cross-route check matched each of 12 length-framed SHA-256 streams including the joined results. This supplements the direct ordered comparisons within each route.

**Adversarial coverage.** Each of the three clean or experimental builds completed 3,878 counted direct comparisons per route plus explicit invariants. Seeded single pieces populated all six packed counts, checked by inspecting the stored count, then alternated one with six, five, four, three and two. Three unequal four-byte keys mapped to one home. Revisit sequences verified the protected home, partner, eviction and replacement. The tests exercised empty and growing results, 7/8/9, 15/16, 31/32, 61–66, 127–129 and 255–257 boundaries, 1,024-byte runs, whitespace, combining marks, CJK and supplementary characters, four BOS/special combinations, malformed surrogate positions and recovery. Callers retained and mutated returned arrays. New encodes, older snapshots and cached results stayed independent.

The suite inspected cleared private slots and released buffers, checked sequential reuse by a second owner of a shared table and verified reference routing on an unsupported rule layout. The disposable `bad` branch flipped the low ID bit on the second occurrence of a single-ID result. Both routes stopped that comparison at zero-based position 1 after BOS, as expected. Neither candidate had a mismatch needing a reproducer.

**Limits.** This was a single-worker encode investigation. It did not rerun the historic decoder comparisons, a new concurrent publication stress, a separate interleaved session campaign, the entire Maven test suite or the qualification pilot before and after warm-up. The checkpoint identity comes from receipts. The GGUF itself was not regenerated or rehashed here. The mixed diagnostic runs cannot establish steady-state behavior for a single isolated policy. No change to the publication protocol or decoder is proposed.

## 6. Next discriminating measurement

**Timing pending.** The preselected claim is the absolute saving in µs per new 4K public-default **vector** request, from prepared Java text through a caller-owned ID array. A is this clean baseline and B is X8a alone. The alternative hypothesis is that branches, layout and other request work absorb the avoided instructions. Scalar, retained, repeated and 32K cells have separate conclusions. X9 is excluded from the screen.

1. **Qualify and freeze.** Obtain a separate uncontested window after release. Follow the host lockdown, measurement protocol v2, `Burr-M4-Benchmark-Process.md` and both evaluation addenda, including existing lock and marker ownership, canaries, cooldown, idle evidence, power and runner checks, discards, stop time and restoration. Revalidate native ledgers, before/after warm parity, required sessions and holdout, all policies, negative controls and the sealed pilot. Verify loaded identities. Pilot two batch sizes, an empty harness, warm stability and drift under the same controls. No diagnostic flags in scored runs. Preserve valid slow and GC-affected results.
2. **Operate one arm at a time.** The compiled, unexecuted `tools/Compare.java` accepts one arm per fresh process. Its proposed pilot starts with 64 warm-prefix cycles, a fresh owner then one defined priming prefix. Use the recorded development order, 600 × 4K or 64 × 32K requests. Proposed batches are 20 or 2 respectively. Repeat cells use the same request counts for comparison, distinct from the shorter counted repeats. Include both calls and joining for a 32K repeat. Keep owned arrays alive and verify every measured result outside the interval. Freeze pilot-supported values and the input manifest before scoring. Keep new text unseen during compiler warm-up. No cross-arm histories.
3. **Fixed screen.** Seed 81709 shuffles equal ABBA and BAAB counts. Each letter is a fresh process. Per eligible cell and pass, schedule four identical-build A/A blocks and four A/B blocks. Keep a separate request-by-request pass for p95. Zero discretionary replacements or extensions. An invalid or incomplete required block stops that claim. Record the raw chronology and reasons. Never replace a valid slow block. A/A must use the same baseline bytes on both sides. Report signed median, median absolute and range by order. Investigate any order bias.
4. **Apply the stricter noise rule.** Preserve the earlier screen's 0.5% empty-overhead limit, 5% magnitude limit on the signed A/A median and 10% on median absolute A/A. Preserve the 10/15/10% repeat half-batch, spread and drift limits and 45% new-text spread limit under their original definitions. Apply any stricter current v2 gates. Do not subtract harness cost. Defer if controls fail, order matters, block directions disagree, or the median percentage saving fails to exceed the largest absolute A/A block percentage. A/A describes noise. Estimate uncertainty separately.
5. **Confirm independently.** Freeze one primary comparison and use a fresh authorized window, new A/A and 12 new independent four-process blocks, six in each order. Average each arm's two per-request times within a block. Report the median of paired A−B in µs and median of A/B ratios. For 12 independent block savings from the same continuous distribution, sorted positions 3 and 10 give an approximately 96% interval for the population median. With serial drift or dependence, label it descriptive and defer. Report both windows separately. Do not treat inner requests as independent process samples.
6. **Decision.** Also report individual-request p95, worker allocation bytes/request, GC, retained memory and peak RSS separated from the post-run verifier. Report valid and rejected counts. Reject any incorrect result. Defer noisy, inconsistent or unconfirmed effects. A minimum useful saving and acceptable tail and memory limits were not supplied. Agree them before a decision. Advance only if the lower confirmed bound clears the useful saving and the predeclared noise threshold in matching units, with acceptable tails and memory.

The manual worker and order file are preparation only. Pilot calibration, the authorized controller's host checks, scorer qualification and all performance results remain outstanding. No scheduled driver is required to inspect this evidence.

## 7. Supporting count tables

### Hit lengths by resolution source

Each entry gives six counts in order from H1 through H6. A dash means zero hits. A shared hit promoted earlier and reused privately appears under its actual private slot on reuse.

| Cell | Home H1…H6 | Partner H1…H6 | Direct shared H1…H6 |
| --- | ---: | ---: | ---: |
| D4N | 1,257,900 / 68,341 / 12,135 / 3,204 / 941 / 23 | 92,304 / 8,232 / 1,349 / 204 / 66 / 4 | — |
| D4P | 151,872 / 21,312 / 960 / 128 / 0 / 0 | 5,248 / 640 / 0 / 0 / 0 / 0 | — |
| D32N | 1,228,262 / 65,075 / 11,780 / 3,256 / 883 / 20 | 88,732 / 10,704 / 1,872 / 301 / 187 / 2 | — |
| D32P | 373,904 / 21,728 / 3,728 / 736 / 0 / 16 | 14,368 / 1,792 / 432 / 0 / 0 / 0 | — |
| R4N | 1,623,546 / 86,782 / 14,516 / 3,850 / 267 / 29 | 68,915 / 22,316 / 4,261 / 678 / 950 / 11 | — |
| R4P | 181,184 / 25,344 / 1,088 / 192 / 0 / 0 | 2,176 / 0 / 0 / 0 / 0 / 0 | — |
| R32N | 1,406,802 / 71,905 / 12,338 / 3,563 / 1,024 / 13 | 63,464 / 23,271 / 4,431 / 580 / 150 / 13 | — |
| R32P | 408,192 / 30,992 / 5,648 / 1,056 / 32 / 32 | 6,240 / 96 / 64 / 0 / 0 / 0 | — |
| W4N | 1,623,546 / 86,782 / 14,516 / 3,850 / 267 / 29 | 68,915 / 22,316 / 4,261 / 678 / 950 / 11 | 9,115 / 2,249 / 404 / 74 / 21 / 1 |
| W4P | 181,184 / 25,344 / 1,088 / 192 / 0 / 0 | 2,176 / 0 / 0 / 0 / 0 / 0 | — |
| W32N | 1,406,802 / 71,905 / 12,338 / 3,563 / 1,024 / 13 | 63,464 / 23,271 / 4,431 / 580 / 150 / 13 | 6,841 / 1,579 / 298 / 46 / 10 / 0 |
| W32P | 408,192 / 30,992 / 5,648 / 1,056 / 32 / 32 | 6,240 / 96 / 64 / 0 / 0 / 0 | — |

### Piece and fallback context

Byte lengths below are for all pieces. ASCII means every byte is below 128. “Slow end” counts calls to `pieceEnd` and “general” counts `generalEnd` entries. A slow boundary can still resolve through the short cache. These are overlapping observations, separate from whole-input reference fallback. The table shows default observations per route. Heap merges are the subset above 62 bytes.

| Cell | 1–8 B | 9–15 B | 16–31 B | ≥32 B | ASCII | Non-ASCII | Slow end / general | Heap calls / steps |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 1,702,504 | 188,725 | 28,525 | 3,492 | 1,915,757 | 7,489 | 10,981 / 9,870 | 248 / 24,086 |
| D4P | 192,640 | 17,344 | 3,840 | 0 | 213,824 | 0 | 64 / 0 | 0 / 0 |
| D32N | 1,474,094 | 164,052 | 25,119 | 3,117 | 1,660,090 | 6,292 | 8,554 / 8,146 | 191 / 16,604 |
| D32P | 413,296 | 39,056 | 11,184 | 16 | 463,280 | 272 | 432 / 400 | 0 / 0 |

In D4N, 1,343,256 of the 1,444,703 hits were at most eight bytes. The generic C2 path still loads both words. Of the hits, 1,439,177 were entirely ASCII. Limited non-ASCII exposure is a reason to keep the targeted Unicode checks.

### Collision and buffer accounting

An occupied miss is a failed key comparison at a nonempty private slot. A static collision is one occupied unequal slot stepped over in the linear short vocabulary search. Insertion counts include filling an empty slot and overwriting an occupied one. A replacement is the latter subset. The long column covers private long replacements only.

| Cell | Occupied home / partner misses | Static collisions | Insert / replace | Long replace | Input / planes / output grows | Old output slots copied |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| D4N | 203,577 / 101,062 | 127,868 | 446,414 / 49,008 | 0 | 909 / 600 / 1,200 | 5,400 |
| D4P | 8,896 / 3,392 | 6,016 | 29,824 / 512 | 0 | 64 / 64 / 128 | 576 |
| D32N | 162,075 / 59,037 | 87,678 | 226,978 / 32,005 | 0 | 118 / 64 / 128 | 576 |
| D32P | 20,864 / 4,368 | 14,384 | 35,648 / 1,456 | 0 | 48 / 32 / 64 | 288 |
| R4N | 138,506 / 41,333 | 57,458 | 64,996 / 33,438 | 8,326 | 3 / 0 / 0 | 0 |
| R4P | 2,176 / 0 | 0 | 0 / 0 | 0 | 0 / 0 / 0 | 0 |
| R32N | 125,246 / 33,506 | 45,683 | 50,498 / 27,102 | 6,950 | 1 / 0 / 0 | 0 |
| R32P | 6,400 / 0 | 0 | 0 / 0 | 128 | 0 / 0 / 0 | 0 |
| W4N | 138,506 / 41,333 | 50,971 | 64,996 / 33,438 | 7,235 | 3 / 0 / 0 | 0 |
| W4P | 2,176 / 0 | 0 | 0 / 0 | 0 | 0 / 0 / 0 | 0 |
| W32N | 125,246 / 33,506 | 41,027 | 50,498 / 27,102 | 6,324 | 1 / 0 / 0 | 0 |
| W32P | 6,400 / 0 | 0 | 0 / 0 | 0 | 0 / 0 / 0 | 0 |

Growth numbers count resizing events. The final column counts old output elements copied during growth, including capacity beyond the logical prefix. In D4N, the two output grows per call are consistent with BOS then ordinary text. Auxiliary scratch also grew 111 times for linked positions, 103 each for part and rank storage, and 142 times for the heap. These counts are separate from output and do not measure bytes allocated or traffic.

## 8. Local evidence and resumption

`$LAB` means the private root supplied separately to the owner. The report contains the decision evidence without requiring access to that directory. Keep the local artifacts private.

| Relative location | Contents |
| --- | --- |
| `base.revision`, `base.tar`, `baseline/` | Verified commit and tree, archive and pristine export |
| `x8a/`, `patches/x8a.patch` | Independent changed source and one-ID diff |
| `x9/`, `patches/x9.patch` | Independent changed source and range-check diff |
| `counter/`, `bad/`, `builds/` | Diagnostic sources, disposable control and isolated class trees |
| `tools/Lab.java`, `tools/Checks.java`, `tools/RouteDigest.java` | Workload, oracle and edge checks, cross-route digest |
| `logs/inputs.json`, `logs/build-*.json`, `logs/commands.jsonl` | Input and artifact hashes, exact private launch records |
| `logs/counters.json`, `logs/{ds,dv,ks,kv,ws,wv}/stdout` | All snapshots, histograms, merge and copy counters |
| `logs/{bs,bv,as,av,rs,rv}/` | Per-run `hotspot.log`, `life.tsv`, `inline.tsv`, `llvm.txt`, `*.asm` and original output. `classes.json` and `origins.txt` occur in every run. |
| `logs/` correctness runs | Prefixes `b/a/r` mean baseline/X8a/X9. In the next position `e/o/d` mean edges/oracle/development. Suffixes `-s/-v` identify routes. `cs/cv` are the cross-route checks and `bad-s/bad-v` the negative controls. |
| `comparison/README.md`, `comparison/orders.tsv`, `comparison/identities.json` | Future one-arm integration, balanced schedule and preparation digests. No scheduler. |

**Exact offline resumption command.** After confirming Toronto time, actual release and current reservations, set `LAB` to the supplied directory and run the following from an available session. It checks saved files, reconstructs the Git tree, verifies patches, run identities, parity completions, compilation records and all 12 reconciliations, and prints the core tables. It cannot launch Java or any benchmark.

```sh
cd "$LAB" && python3 -I -B tools/audit.py --release-checked "$(TZ=America/Toronto date +%F)"
```

The date argument is an operator attestation for later offline review. Only use it after the actual ownership check. It cannot unlock a build or a measurement. The local guard also checks the marker, lock use, competing jobs and cutoff. If it declines, preserve the evidence and review the reported coordination state before continuing. For an approved same-day **untimed** replay of an individual check, use a fresh output label, for example `cd "$LAB" && python3 -I -B tools/run.py run x8a vector edge replay-x8a-edge-v harness2`. That check requires the original read-only development definition. The offline audit needs no model or external fixture.

**Custody.** The assignment completed without a protected-period interruption. The guard used a 21:25 Toronto stop ahead of the 21:30 fallback and the 23:00 schedule. No measurement lock was taken and no reservation was changed. Production and neighboring repositories, their indexes and Git metadata, frozen kits, overnight drivers, scheduled processes, existing evidence, installed software and host settings were left untouched. The private copies and logs remain in place. No background job, integration, upload, commit or push was made.
