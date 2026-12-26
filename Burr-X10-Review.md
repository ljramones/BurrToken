# Burr X10 architectural review

**17 December 2026 · Java 25 on Apple silicon · Untimed local evidence**

## 1. Decision for the screen

| Candidate | Disposition | Why and when to measure |
| --- | --- | --- |
| **C** · X10a alone | **Ready for isolated timing** | On new 4K public-default text, 88.52% of pieces can skip the second input word. Both scalar and vector HotSpot callers do skip it. Compare A/C if X8a loses or time permits. |
| **D** · unchanged X8a plus the same X10a | **Ready for isolated timing** | Both shortcuts apply to 66.90% of all primary pieces. The inlined caller performs both on the same path. If B leads the existing A/B screen, prioritize B/D, then verify A/D. |

**Preserve Claude’s A/B screen first.** A is the pristine feature revision and B is A plus the existing one-ID emitter. D has a credible mechanism for further savings over B. Only paired observations can establish that improvement. Neither patch has a latency result. Same-night selection remains Claude’s decision under the existing gates.

**Strongest counterargument.** The discarded load is adjacent to the first and may already be served by the same cache line. The processor can overlap a load with other work. Every 1–15-byte piece now encounters a real conditional branch. The 9–15-byte case takes a side path and jumps back. In the primary sample, the outcome changed on 17.25% of consecutive short-key decisions and on 34.04% at the first piece of a window. X8a already changes control flow for many of the same hits. Code layout or branch costs could offset the reduction in instructions. The strongest evidence for a screen is the disappearance of work in the generated caller, coupled with the frequency of that exact path.

## 2. Change and proof of key identity

Use `src/main/java/org/dynamisengine/burr/` as the source root. The change in C and D is confined to `PackedEncoder.piece`. After the unchanged test for lengths over 15, the short-key construction is equivalent to the following.

```text
low  = loadLE64(input, start) & KEEP_LOW[length]
high = (long) length << 56
if length > 8
    high |= loadLE64(input, start + 8) & KEEP_HIGH[length]
continue with the existing hash, table probes and emission
```

### Why the skipped bytes carry no information

1. `pieces` (C lines 128–155) runs over ordinary text in bytes. The window path enumerates strictly increasing end positions. `starts` excludes offset zero. The slow `pieceEnd` path consumes a nonempty span. Empty input makes no piece. The diagnostic build also rejected nonpositive spans. Lengths ≥16 go to `longPiece` before either short mask lookup.
2. The byte-array VarHandle is little-endian. In lines 26–46, `KEEP[0]` is zero by Java array initialization. For k from 1 to 8, `KEEP[k] = -1L >>> (64 - 8*k)`. The low mask uses `min(n,8)`. At eight bytes the shift is zero, retaining **all 64 bits**, including the sign bit. The high mask uses `max(n-8,0)`. Thus for 1–8 bytes the original second load is ANDed with exactly zero, independent of padding or following text.
3. For 9–15 bytes, one through seven bytes from the second word survive. They occupy only its low 8–56 bits. The length tag occupies bits 56–63. OR with the tag is order independent. The array index and second load are unchanged when needed. `load` reserves 192 bytes of padding and fills past the logical end (C lines 363–428). The split neither adds a read nor weakens a Java bounds check. The position and length contracts hold even when the final piece ends at the last logical byte.
4. The hash remains `(low ^ rotateLeft(high,29)) * 0x9e3779b97f4a7c15L` with Java long wraparound. The home index is the unsigned high hash bits shifted left two. Equal words imply equal hash and home. The partner remains `home ^ 4`. Two pieces can share the entire low word yet differ in the length tag or ninth byte. **Both stored high-key comparisons must stay.**

### Consumers and state

- In C lines 248–257, equality on both words governs each private hit. `place` (311–315) checks the resident high word for occupancy and rehashes its two saved words before choosing a replacement. A positive tag also keeps a zero-filled key distinct from the empty sentinel.
- On a private miss, `newPiece` (279–308) passes the same words and hash to `WordTable.find`, promotes both words and both payload longs on a shared hit, or probes `Vocabulary.shortPiece`. Static vocabulary construction (690–708) zero-pads each short piece and tags the second word. Lookup (735–740) compares both words until a match or empty slot.
- A static hit writes one ID directly. A merge uses the original input range. Results of up to six IDs can be inserted with the same low and high words, and offered to `WordTable.add`. Its acquire reads, claim and release publication at `WordTable.java` 46–66 remain unchanged. The 16–31-byte shared encoding and longer routes have separate keys and were left alone.
- D includes B’s exact `emit` change. A verified single stores the first 20-bit field and returns the next cursor. The result copy exposes only the logical prefix. Growth, fallback, controls, private lifetime and ownership are unchanged. Public default still creates per-call state. A retained encoder keeps private state until cleared. No new cache or cross-request reference was introduced.

## 3. Exact reach and overlap

A disposable build of D recorded entry into the actual short branch and the actual one-ID return in `emit`. Plain per-worker counters were read after each cell. The four categories below are mutually exclusive. “X10 only” includes short static successes, short misses and multi-ID hits that take the 1–8-byte branch. “X8a only” means a one-ID emitter hit on 9–15 bytes. “Neither” includes all ≥16-byte pieces. Controls are excluded from the piece denominator.

| Cell | Pieces | Neither | X10 only | X8a only | Both | Both / pieces |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Public 4K new | 1,923,246 | 157,157 | 415,885 | 63,585 | 1,286,619 | 66.90% |
| Public 4K repeat | 213,824 | 13,952 | 42,752 | 7,232 | 149,888 | 70.10% |
| Public 32K new | 1,666,382 | 121,227 | 228,161 | 71,061 | 1,245,933 | 74.77% |
| Public 32K repeat | 463,552 | 34,352 | 40,928 | 15,904 | 372,368 | 80.33% |
| Retained 4K new | 1,923,246 | 109,003 | 121,782 | 111,739 | 1,580,722 | 82.19% |
| Retained 4K repeat | 213,824 | 9,088 | 21,376 | 12,096 | 171,264 | 80.10% |
| Retained 32K new | 1,666,382 | 93,553 | 102,563 | 98,735 | 1,371,531 | 82.31% |
| Retained 32K repeat | 463,552 | 31,072 | 18,048 | 19,184 | 395,248 | 85.27% |
| Shared 4K new | 1,923,246 | 107,077 | 114,593 | 113,665 | 1,587,911 | 82.56% |
| Shared 4K repeat | 213,824 | 9,088 | 21,376 | 12,096 | 171,264 | 80.10% |
| Shared 32K new | 1,666,382 | 92,035 | 97,240 | 100,253 | 1,376,854 | 82.63% |
| Shared 32K repeat | 463,552 | 31,072 | 18,048 | 19,184 | 395,248 | 85.27% |

**Primary reconciliation.** The intersection is **1,286,619**, exceeding the prior lower bound of 1,248,757 by 37,862. Adding 415,885 gives 1,702,504 entries into X10. Adding 63,585 instead gives 1,350,204 entries into X8a. There were 1,766,089 pieces eligible for at least one change, or 91.83%. Of all X8a hits, 95.29% were also eligible for X10. The two changes remove distinct work on the same path. Their joint effect on latency cannot be inferred from these counts.

For the 1–8-byte subset, 1,250,464 home and 92,792 partner hits give the original **1,343,256** short hits. Of those, 1,200,031 home and 86,588 partner hits returned one ID. The other 56,637 hits were multi-ID. The 359,248 private misses resolved to 316,397 direct static hits and 42,851 merges. Those direct static hits bypass `emit` entirely. Over both short length groups the result is 1,444,703 hits and 446,526 private misses. The combined emitter wrote 1,647,027 logical elements versus 4,347,435 in the archived baseline. The difference is exactly twice the single-hit count. This is the original X8a opportunity, with no additional output reduction attributed to X10.

### Workloads and controls

Reused the archived seed-777 development order, split evenly between Java and Markdown. The corpus builder rejected files with more than 10% overlap in substantial lines against previously seen material. “New” means one pass through those documents in the cell. There is no guarantee of source-file independence across sets. The 4K and 32K labels describe byte-matched workload families. Repeat cells use development proxies. No sealed timing data was explored.

| Workload | Warm requests | Counted requests | UTF-8 bytes | Owned encode returns | Final IDs |
| --- | ---: | ---: | ---: | ---: | ---: |
| 4K new | 64 | 600 | 8,539,800 | 600 | 2,217,804 |
| 4K repeat | 8 | 64 | 910,912 | 64 | 250,752 |
| 32K new | 16 | 64 | 7,393,216 | 64 | 1,924,335 |
| 32K repeat | 8 | 16 | 1,848,304 | 32 | 524,768 |

The short repeat uses the first 4K document. The longer proxy combines a UTF-8-aligned 101,286-byte prefix of the first 32K document and the short repeat in two calls. `EncodeOptions.RAW` adds one BOS per call with special parsing disabled. The second BOS is removed on assembly. Each new document is a single call. All returns are caller-owned. Counts exclude warm requests. Fresh histories were created between cells, with counters reset after warm-up. Public, retained `newEncoder()` and an optional retained owner using `newWordTable(2)` ran in separate scalar and vector JVMs, one worker each. The shared policy tests sequential use only.

**Each table row is one route’s result.** Every scalar row matched its vector counterpart exactly. Counters reproduced every historical field after accounting for the two stores X8a removes per single. The new build directly verified the membership of each category against length, resolution source and output count, and compared every returned ID against a separately loaded clean library.

### Byte lengths and probe mix

These byte histograms are identical across policies and routes.

| Cell | 1–7 B | 8 B | 9 B | 10–15 B | ≥16 B | 1–8 B | 1–8 B / pieces |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 4K new | 1,622,282 | 80,222 | 56,123 | 132,602 | 32,017 | 1,702,504 | 88.52% |
| 4K repeat | 183,360 | 9,280 | 8,128 | 9,216 | 3,840 | 192,640 | 90.09% |
| 32K new | 1,405,300 | 68,794 | 48,498 | 115,554 | 28,236 | 1,474,094 | 88.46% |
| 32K repeat | 404,896 | 8,400 | 8,176 | 30,880 | 11,200 | 413,296 | 89.16% |

The following triples are home hits, partner hits and private misses. A shared success is a subset of private misses. The 16-byte cutoff occurs before all of these probes.

| Cell | 1–8 B home / partner / miss | 9–15 B home / partner / miss | Shared hits ≤8 / 9–15 |
| --- | ---: | ---: | ---: |
| Public 4K new | 1,250,464 / 92,792 / 359,248 | 92,080 / 9,367 / 87,278 | 0 / 0 |
| Public 4K repeat | 163,264 / 5,376 / 24,000 | 11,008 / 512 / 5,824 | 0 / 0 |
| Public 32K new | 1,213,047 / 89,933 / 171,114 | 96,229 / 11,865 / 55,958 | 0 / 0 |
| Public 32K repeat | 370,528 / 15,584 / 27,184 | 29,584 / 1,008 / 8,464 | 0 / 0 |
| Retained 4K new | 1,589,423 / 72,829 / 40,252 | 139,567 / 24,302 / 24,856 | 0 / 0 |
| Retained 4K repeat | 190,464 / 2,176 / 0 | 17,344 / 0 / 0 | 0 / 0 |
| Retained 32K new | 1,370,903 / 72,179 / 31,012 | 124,742 / 19,730 / 19,580 | 0 / 0 |
| Retained 32K repeat | 407,120 / 6,176 / 0 | 38,832 / 224 / 0 | 0 / 0 |
| Shared 4K new | 1,589,423 / 72,829 / 40,252 | 139,567 / 24,302 / 24,856 | 8,824 / 3,040 |
| Shared 4K repeat | 190,464 / 2,176 / 0 | 17,344 / 0 / 0 | 0 / 0 |
| Shared 32K new | 1,370,903 / 72,179 / 31,012 | 124,742 / 19,730 / 19,580 | 6,504 / 2,270 |
| Shared 32K repeat | 407,120 / 6,176 / 0 | 38,832 / 224 / 0 | 0 / 0 |

### Consecutive decisions

S denotes 1–8 and L denotes 9–15 bytes. The branch stream skips ≥16-byte pieces, which never encounter the new test. It continues across calls within a counted cell, resetting at its start. SS, SL, LS and LL sum to the number of such decisions minus one. The final column instead compares ≤8 versus >8 across **all** pieces, including ≥16. It is a separate distributional check. Neither frequency estimates a hardware misprediction rate.

| Cell | SS | SL | LS | LL | Switches | Switch % | All-piece switch % |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 4K new | 1,539,420 | 163,083 | 163,083 | 25,642 | 326,166 | 17.25% | 19.39% |
| 4K repeat | 177,663 | 14,976 | 14,976 | 2,368 | 29,952 | 14.26% | 17.12% |
| 32K new | 1,332,093 | 142,000 | 142,000 | 22,052 | 284,000 | 17.34% | 19.51% |
| 32K repeat | 378,639 | 34,656 | 34,656 | 4,400 | 69,312 | 15.32% | 18.69% |

The compiler emits three copies of the length split. Counting successive decisions at each source location separately gives a more specific picture for public 4K new text.

| Site | 1–8 B | 9–15 B | ≥16 B | Both | S/L switches | Rate |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| First in window | 99,854 | 34,646 | 12,462 | 65,318 | 45,786 | 34.04% |
| Remaining in window | 1,592,563 | 153,598 | 19,142 | 1,214,848 | 270,954 | 15.52% |
| Slow boundary | 10,087 | 481 | 413 | 6,453 | 842 | 7.97% |

The remaining-pieces loop accounts for **94.42%** of joint opportunities. The first piece in a window has the highest switch rate. These per-site transitions omit transitions between different sites, so their sums need not equal the merged stream.

## 4. Key and output verification

### Key tuples before output comparisons

Four disposable variants inserted a capture immediately after the actual `piece` code computed the home slot. This recorded low word, high word, full 64-bit hash and home index before reading the table. A byte-at-a-time unsigned reference independently assembled the words and used explicit shifts for rotation. On each route, the A/C and B/D binary tuple streams matched byte for byte. All eight streams had SHA-256 `9ea88bbe68fe380261f6f12665a6dd8cf5cb5069383f3ca72f28eb8509ad9d5e`.

- **67,320 tuples per arm and route.** Eleven private table widths (4 through 13 bits and 16 bits), 15 lengths, 34 starts or end alignments, six byte patterns and two suffix fills. Starts included 0–7, 56–71 and 120–127, plus cases ending exactly at 64 and 128. Patterns included zeroes, all bits set, high-bit bytes with embedded zeroes, equal prefixes, two different ninth bytes and seeded arbitrary bytes. The trailing 192 bytes changed without changing the logical key. Another 176 length-16 calls per trace bypassed short capture.
- **Checks against clean C and D.** For each tuple the real, uninstrumented `piece` was invoked once with a seeded home hit and once with a partner hit behind a same-low, wrong-tag home entry. The returned cursor and chosen result distinguished the slots. Each route passed 67,320 home and 67,320 partner checks per candidate.
- **Public collision.** A separate public test generated three alphabetic pieces 10, 11 and 12 bytes long. They share the low word and home index 59,028 with 16-bit private addressing, with distinct ninth bytes and high tags. Revisits, partner eviction and re-insertion retained the correct keys. Across all four arms on both routes, this test plus boundary, BOS, zero-byte and Unicode examples made 8,170 successful comparisons per arm and route.
- **Negative control.** A disposable variant changed the split to load the second word only above nine bytes. A nine-byte piece starting at 63, with bit 7 set on byte nine, preserved low but failed high and hash on both routes. An initial direct-only negative run detected the fault but failed the harness’s vector-load check. It is excluded. A public route call followed by a fresh owner fixed the harness, and both negative controls were repeated. No clean candidate failed.

### Ordered results

Used the approved Llama 3.1 8B Instruct Q4_K_M definition, the prior pinned receipt and existing development replica of oracle outputs. The tokenizer profile was `burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3`. The receipt pins llama.cpp `1579b02545274244eb159d204218d8dfab37baf0` and checkpoint SHA-256 `667b0c1932bc6ffc593ed1d03f895bf2dc8dc6df21db3042284a6f4416b06a29`. The definition SHA-256 was `d4b6fbfa3f2273b96f23eec8e449afa58885e73def20d85442d86d564bddfd2c` and the verified pinned rows SHA-256 was `31999faaa9ec3335ccf08dc7a710fd5a95282ecd9b81e182dbbf471eb315bde9`.

C and D were checked independently on scalar and vector with a clean isolated baseline loader. **Every listed comparison passed.** For each candidate, route and policy (public, private retained and optional shared), the replay covered the following.

| Saved evidence | Cases per policy | Checks |
| --- | ---: | --- |
| Pinned | 2,660 | Every ordered encode ID and length with recorded BOS and special settings |
| Planned | 124 | 115 raw, four BOS, three control, one BOS plus EOS and one EOS. Requested EOS was appended by the driver. |
| Actual prompt ledgers | 2 | All 4,096 and 32,768 positions. The long prompt used two calls and removed the second BOS. |
| Archived documents | 1,152 | 4K warm/scored 256/768 and 32K warm/scored 32/96 |
| Total | **3,938** | **3,939 calls per policy, 11,817 per candidate and route** |

Each candidate and route also matched the baseline for 2,592 development calls including warm-ups and assembly components, plus 3,878 comparisons from the original edge suite and additional invariants. These exercised one through six cached IDs, alternating single and extended hits, collisions, output growth and mutation, cleared state, multiple control policies, Unicode around 7/8/9, 15/16 and 64-byte boundaries, malformed-surrogate positions and recovery, shared promotion between sequential owners and unsupported-layout reference routing. The historical A/B checks were available in the verified lab. The new public collision test and tuple checks included rebuilt A and B.

**Limits.** This is saved oracle replay. No new native run, independent GGUF rehash, decoder campaign, concurrent publication stress or full qualification rehearsal occurred. The checks used one worker per JVM. No timing, memory-rate or hardware-counter evidence was collected.

## 5. Generated arm64 code

### Comparable captures

The reference captures for A and B used the identical library class hashes, `Lab.class`, workload and Java options. C and D used fresh single-worker processes with Eclipse Adoptium Temurin `25.0.4+7-LTS`, BSD aarch64, ordinary tiering and default thresholds, `-Xms256m -Xmx1g -XX:+UseG1GC -XX:-UsePerfData`. Scalar omitted `jdk.incubator.vector`. Vector added it with `--add-modules`. Actual `encoderPath()`, application code sources, build manifests and class-load logs were checked. Vector loaded `VectorPlanes` and compiled its helpers. Scalar omitted that class. New vector `flags/trade/join` final IDs were 1874/1947/1884 for C and 1846/1925/1856 for D.

Each compilation workload mixed 4,800 4K requests, 1,200 per combination of new or repeat and public or retained, plus 150 public new 32K and 75 retained two-call 32K repeats. That gives 5,025 requests and 5,100 calls. The length-framed output digest across all eight A/B/C/D route captures was `c03058b894a005867b6775e1289861748b21cbcaad4a5385201aaa7b9467c1c5`. This profile establishes generated code for a mixed workload. A separately trained single-policy process may compile differently.

Diagnostics used `-XX:+UnlockDiagnosticVMOptions -XX:+PrintCompilation -XX:+PrintInlining -XX:+LogCompilation`, private log files, class-load logging and scoped `CompileCommand=print` selectors. No forced inlining or exclusions. With `hsdis` unavailable, the lab’s unchanged decoder extracted HotSpot main-code bytes at their logged addresses and checked every LLVM-decoded 32-bit word and contiguous address against the original arm64 image. Offsets below are hexadecimal from the main-code start of the indicated normal-entry `PackedEncoder.pieces`. They describe control flow and instructions, without cycle or branch sampling.

### Which version matters

| Arm and route | Log | Level-4 OSR IDs | Level-4 normal `pieces`, last live | Main bytes | Change vs same-route parent | Standalone `piece` final | `emit` C2 |
| --- | --- | --- | --- | ---: | ---: | --- | ---: |
| A scalar | prior `bs` | 825 | 844 → 876 → **930** | 5,064 | — | 929 | 776 |
| A vector | prior `bv` | 1792 | 1808 → 1846 → **1912** | 5,104 | — | 1911 | 1843 |
| B scalar | prior `as` | 836 | 853 → 877 → **939** | 5,112 | — | 938 | 784 |
| B vector | prior `av` | 1817, 1841 | 1854 → 1878 → **1946** | 5,216 | — | 1944 | 1785 |
| C scalar | `cs` | 823 | 845 → 876 → **937** | 5,064 | 0 vs A | 935 | 781 |
| C vector | `cv` | 1803, 1829 | 1851 → 1867 → **1932** | 5,168 | +64 vs A | 1931 | 1768 |
| D scalar | `ds` | 822 | 836 → 870 → **924** | 5,144 | +32 vs B | 923 | 777 |
| D vector | `dv` | 1785, 1813 | 1824 → 1851 → **1901** | 5,248 | +32 vs B | 1898, level 2 | 1837 |

OSR means on-stack replacement. Earlier normal versions in each chain became non-entrant. For C and D, the `uncommon_trap` records identify `unstable_if` at inlined `piece` bytecodes 157 and 127, the partner and home high-key branches. The new length test is bytecode 53. Final normal `pieces` stayed entrant at log close. In D vector the standalone level-4 `piece` versions 1740 and 1850 were invalidated, leaving level 2 for that method. **The final normal caller under analysis is C2 1901**, which inlines all three copies of `piece`, `hash` and `emit`.

All eight callers retain those same inlining decisions. The vector fill wrapper inlines, with calls to flags, trade and join. Scalar fill remains a call. The window, slow boundary, long and miss helpers remain out of line. The small size changes include slow paths and padding. Each candidate still has three hash continuations, one for each existing site, with no duplicated lookup after the split. The frame adjustment is 160 bytes throughout. In the vector remaining-pieces loops, input/output spills and reloads survive. A has stores +068c/+0690 and reloads +06d8/+062c, B +0648/+064c and +0694/+0770, C +063c/+0640 and +0688/+05dc, D +05f8/+05fc and +0644/+06f4. There is no evidence of a reduction in this stack traffic.

### What changes at each site

A and B execute both input loads for all 1–15-byte pieces. In the vector remaining-pieces loop A 1912 reads input at +06e4 and +0720, with the second guard +0714/0718 and high mask +071c. B 1946 reads at +06a0 and +06dc with the second guard +06d0/06d4 and high mask +06d8. Scalar A 930 reads at +06b4/+06f0 and B 939 at +0660/+069c.

For C and D each cell below gives **branch / second input load / common hash**. A signed greater-than branch takes the 9–15-byte side path. For lengths 1–8, execution falls through directly into the rotate for hashing. No conditional select speculatively supplies a loaded second word in this instruction stream.

| Final caller | Slow boundary | First in window | Remaining in window |
| --- | --- | --- | --- |
| C scalar 937 | `024c / 09b0 / 0250` | `0468 / 0874 / 046c` | `066c / 076c / 0670` |
| C vector 1932 | `0288 / 09fc / 028c` | `04a8 / 08bc / 04ac` | `06ac / 07b0 / 06b0` |
| D scalar 924 | `0240 / 09bc / 0244` | `0440 / 0844 / 0444` | `0628 / 072c / 062c` |
| D vector 1901 | `0278 / 0a04 / 027c` | `0478 / 0888 / 047c` | `0668 / 076c / 066c` |

**C vector 1932.** At +0654/0658 lengths over 15 divert to long processing. The first input range guard +0664/0668, first input load +0690, unsigned mask index guard +0694/0698, low mask load +069c, length shift +06a0 and low AND +06a4 survive. The new compare and branch at +06a8/06ac skip the entire high data path through eight bytes. The longer arm materializes the mask address, checks start+8 at +07a4/07a8, loads the mask at +07ac and input at +07b0, combines them and jumps from +07bc to +06b0. Home key loads +06f0/+0708 and comparisons +06f4/+070c remain. The partner XOR is +0714, with its high load +059c. C still writes three IDs at +05e4/+05fc/+0604 on a one-ID hit. Scalar C 937 likewise keeps the first input +0650, table high load +06c8 and stores +05a4/+05bc/+05c4.

**D vector 1901, one joint hit.** Selected instructions from the remaining-pieces loop follow in execution order. The omitted lines include address setup and guards.

```text
0610–0614  cmp length, 15 and b.gt           long path before short-key code
0620–0624  cmp start, bound and b.hs          first input range guard
064c       ldr x16, [x7, #0x10]             first input word
0650–0654  cmp length, 16 and b.hs           low-mask index guard
0658       ldr x4, [x4, #0x10]              low mask
065c       lsl x6, x17, #56                 length tag
0660       and x5, x4, x16                  masked low key
0664       cmp w12, #8
0668       b.gt @0740                       skipped for lengths 1 through 8
066c       ror x12, x6, #35                 common hash, then XOR and multiply
06ac       ldr x2, [x12, #0x10]             home low key
06b0       cmp x2, x5
06c4       ldr x12, [x12, #0x18]            home high key from table
06c8       cmp x12, x6
06e0       ldr x3, [x21, #0x20]             packed IDs
06e4       and w2, w3, #0xfffff             first field
06e8       lsr x12, x3, #60                 count
06fc       str w2, [x22, #0x10]             sole ID store on this hit
0704       add w4, w19, #1                  next cursor
0708       cmp w2, #1
070c       b.eq @05d0                       continue without fields 2 and 3
```

D’s 9–15-byte arm +0740–0778 includes the start+8 guard +0760/0764, high mask +0768, second **input** load +076c, AND, OR and branch back to +066c. It pays the new decision and return jump. The **table** high load at +06c4 is still required. Home and payload checks remain +06a8/+06c0/+06dc. Mismatches reach partner XOR +053c and key comparisons +0550/+0568, joining at +06d0 on success. The first output guard remains +06ec/06f0. Only multiple IDs reach shifts +0710/0714, the cursor+5 guard +0724/0728 and paired store +072c. The other D vector sites store once and branch away for multi-ID results at +0318/0320 and +0518/0520.

Scalar D 924 retains first input +060c, low mask +0618, conditional high mask/input +0728/072c and cache high +0684. Its first ID store +06bc and branch +06cc bypass shifts +06d0/06d4 and paired store +06ec on a single. **No X10b was warranted.** Every final caller moved the high data work off the target path and shared the continuation. Static paths establish a mechanism. Actual memory traffic, pipeline effects and elapsed savings remain open.

## 6. Reproducibility and handoff

**Base.** The private lab belongs to the current user. The previous audit verified production commit `9db49c2af1a5163e83aca244e838001726adad83` and reconstructed tree `4ad10b4ddeca84bb6bb60549179c01a68d40df0b` from its export. The original manifests and patch identities passed. All new work is under a fresh private `$RUN` within `$LAB`. A and B were rebuilt from the archive and the original X8a patch. Their source trees and all compiled class hashes match the previous versions. X9 is absent. No source from a live checkout entered these builds.

**Apply exactly one patch appropriate to the starting state.** The combined patch already includes X8a. The X10-only hunk is independent of the emitter. A patch tool may therefore accept that hunk on either base. Identify the actual parent and expected final source by hash.

| Patch | Required base and result | SHA-256 |
| --- | --- | --- |
| `patches/x8a.patch` | A → B only, original unchanged | `386fe5a672c500828158234f27dbfe3f9ac39013c494fab099aa0c97de658fe5` |
| `patches/x10.patch` | A → C | `7f7edc566bfbe1cc043e67b4a795c8e8c334a11d1faf37ad22f9c3a9a44de86c` |
| `patches/x8a-x10.patch` | A → D, includes X8a once | `ddcd1afe417d542fc54ac4e45b7215bf8e524ca4e324d1625e283e1b131da69b` |
| `patches/x10-on-x8a.patch` | B → D, contains only X10 | `7fde96444d6974e2085e17f3f40e511ad9fbe35fc345fbfff448a631d21c4ffd` |

| Arm | Directory | `PackedEncoder.java` SHA-256 | `PackedEncoder.class` SHA-256 |
| --- | --- | --- | --- |
| A | `baseline` | `7bb85b63601f1251fa2ed64903354da2b432b6e22128650012b7541a0bacd80c` | `6b302cc1d56d7cdfd20b18d1c281361a3abd3f51f2c6df447f06191264dc3d59` |
| B | `x8a` | `bbd4037caf58fc4faa5a16a8bb1b81de68c648b1c64270f3327d5239a874bfe9` | `ed0665349b2c3951cb73cdaf6ecaab039fc34bf252b493c7bcd877d58de1cb5f` |
| C | `x10` | `b0a05d83733909e086238352ace4b694b6a16d11c37c29aa930b36ad6d253432` | `32f6debb8a452a4bf5e6cbd982da1f2bed7ce078b195caaa730c1ed8e753b17e` |
| D | `both` | `933a3260060bd3f8b0ef0567afba8cd58911a3adba26e94359ca4a5a8ba48802` | `8a75fdd619bbcaa33dfc5f95a4c4e05f602ed056bf05ac3a6069b91675ccf4ec` |


The patches passed dry checks and actual `git apply --no-index --whitespace=error` against fresh private exports. All file names, modes and bytes agreed for direct C, direct D, B plus the X10 delta and B plus the identical C hunk. The complete-tree comparison also verified the absence of symlinks and hard-linked files in the source copies. The only production-file difference is `PackedEncoder.java`. The diagnostic variants for key capture, deliberate faults and joint counters never enter a clean arm.

The build used ten production sources per arm and `javac -proc:none --release 25 --add-modules jdk.incubator.vector -encoding UTF-8` with private directories, no network and no Maven state. `HANDOFF.md` contains the exact guarded build recipe. `logs/commands.jsonl`, `logs/build-*.json` and per-process `classes.json`, `origins.txt` and `loaded.log` identify commands, sources and loaded binary trees. `logs/sources.json` and `verification/` preserve patch and tree checks. `logs/key*/keys.bin` holds local tuple records. `logs/overlap.json` and `logs/p*/stdout` preserve counter data. Compiler records include `hotspot.log`, `life.tsv`, `inline.tsv`, `llvm.txt` and `PackedEncoder.pieces.asm` under each run label. Prior A/B compiler logs remain in the original lab. The review above includes the decision evidence independently of those local files.

During a clear interval under the existing guard, the owner can verify saved records with `cd "$RUN" && python3 -I -B tools/audit10.py`. This reads the evidence and invokes only passive coordination checks. It has no Java or benchmark launch path. If the guard declines, stop and recheck actual reservations and release. No interrupted task needs automatic resumption.

## 7. Same-night decision plan for Claude

**No screen was launched.** Claude alone may conduct measurements in a separately authorized quiet interval under the current lockdown and measurement protocol v2. The private lab’s earlier comparison example supports only the original two arms and grants no authorization. Keep the registered comparisons, order rules and fallback available.

1. **Primary operation.** Measure public-default vector encoding of new 4K text from prepared Java strings through caller-owned ordered IDs. Freeze input and profile identities, policy, warm-up, initial history, JVM flags, budgets, timer boundaries and verified class hashes. Separate 32K, repeated, retained and scalar results. Include the full two-call assembly where appropriate. Check outputs outside timed intervals. Use clean classes without counters, tracing or compiler diagnostics.
2. **Keep the existing A/B screen first.** If B leads, prioritize B/D to learn whether X10 still helps, then verify A/D for the total change. If B loses, C remains eligible for A/C. With time for all contrasts, A/C isolates X10, B/D measures its incremental value with X8a and A/D measures the combination. Stop X10 work before it could encroach on rehearsal or require another benchmark night.
3. **Pairing and noise.** Use the current matched identical-build A/A controls, fresh processes, balanced ABBA/BAAB order, canaries, cooldown, idle checks, stability tests, fixed stopping rules and whole-block rejection criteria. Keep valid slow blocks. Preserve the existing noise gates, including directional consistency and the stricter comparison with the largest absolute A/A block effect. Report absolute µs per request saved, ratios, block chronology, uncertainty, separately measured individual-request p95, allocation per request, retained memory, peak RSS and GC. Reject incorrect outputs. Defer noisy, order-dependent, unstable or tail/memory-regressing candidates.
4. **Interaction.** For each complete matched four-arm block, use the same per-request units and compute `(B − D) − (A − C)` in µs. Positive means X10 saves more alongside X8a. Summarize paired interactions with uncertainty. Unmatched pair summaries cannot supply that contrast. Never add separately estimated speedups.
5. **Same-night eligibility and claims.** Only a material improvement beyond measured noise that also satisfies the current stability, tail and memory gates is eligible. The exact selected kit must pass verification, freezing and full rehearsal with the required idle margin before the 23:00 Toronto launch. Otherwise use the registered `kit-20261217t` fallback. Preserve independent confirmation with fresh controls before making any performance claim. EI 5x release qualification is an independent decision.

**Custody.** All work completed in the daytime before the 21:25 Toronto cutoff with checks of time, reservations, the existing guard, lock use, marker and competing activity. No performance benchmark, rehearsal, lock acquisition, marker change or scheduled action occurred. No prior lab file, Claude checkout, kit, installed runtime, overnight driver, release or host setting was changed. No integration, commit, push, external transmission or background process was initiated.
