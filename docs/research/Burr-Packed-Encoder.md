# Burr · A faster Java 25 encoder

**Research note · 17 December 2026 · ExpressoInference and NNJava**

Burr now has a research encoder that is 6.5 to 32 times faster than the earlier Java 25 vector version and returns exactly the same IDs as llama.cpp. It beats Hugging Face Tokenizers 1.0 on all four workloads and takes 26 to 42% longer than Gigatoken. It is plain Java 25 with the Vector API and no outside libraries.

The timings below are trials on a Mac in normal use. The scored benchmark is scheduled for the night of 17 December. Use its numbers when they exist.

**Updated on the afternoon of 17 December.** The encoder is now the library's default, and its last change merges words side by side. The section "Now in the library" has the current figures. Tonight's benchmark times that library. The tables before that section describe the research encoder, which remembered words between requests.

## Results

Microseconds per request on an M4 Max, one thread. Lower is better.

| Encoder | 4K repeated | 4K new text | 32K repeated | 32K new text |
|---|---:|---:|---:|---:|
| Original EI tokenizer * | 733 | 679 | 5,372 | 6,811 |
| llama.cpp * | 510 | 679 | 4,992 | 5,423 |
| JTokkit * | 472 | 534 | 3,715 | 4,309 |
| tiktoken * | 441 | 450 | 3,600 | 3,675 |
| Earlier Burr, Vector API | 540 | 418 | 3,634 | 3,413 |
| New Burr, scalar path | 22 | 61 | 182 | 543 |
| **New Burr, Vector API path** | **17** | **58** | **151** | **522** |
| Hugging Face 1.0.0 | 40 | 76 | 355 | 614 |
| Gigatoken 0.11.0 | 13 | 46 | 106 | 367 |

\* One run with a shorter warm-up. The others are medians of five runs. Hugging Face, Gigatoken and tiktoken were called through Python, which adds a small cost.

"Repeated" sends the same prompt many times, so a tokenizer that remembers words does very well. "New text" sends documents the process has not seen, which is the fairer test. On new text at 4K, one thread handles about 245 MB per second, against about 21 MB for the original EI tokenizer.

## What was checked

Both paths of the new encoder returned llama.cpp's IDs for 2,660 pinned cases, 124 planned cases, both prompts and 1,152 new documents. A separate test compares them with Burr's reference encoder on window edges, sampled Unicode characters and random text. Planted bugs that change the output were caught.

## How it got faster

The old encoder turned text into code points, classified each one, walked them to find pieces, hashed each piece byte by byte and followed pointers to compare it. It kept nothing between calls.

| Step | What changed | 4K repeated | 4K new text |
|---|---|---:|---:|
| Earlier scalar encoder | Starting point | 510 | 500 |
| 1. Packed keys | Read UTF-8 directly. Pack short pieces into two longs and look them up in one step. Remember merged pieces | 31 | 83 |
| 2. Piece starts as bits | Find boundaries 64 bytes at a time with bit arithmetic | 26 | 72 |
| 3. Cheaper merges and table | Store merge order and result together. Keep common pieces in their first place | 22 | 63 |
| 4. Branch-free merging | Do the same work at each step, so the processor has nothing to mispredict | 21 | 59 |
| 5. Vector API | Classify the whole text in three short vector passes | 18 | 55 |

These are development documents, so they differ slightly from the results table. Step 5 was timed in a different harness and is scaled here from its measured gains of 17% and 6%.

**The largest gain came from step 1.** Most pieces are short and already in the vocabulary, so finding them with one comparison matters more than anything done afterwards.

**The vector kernel needed care.** The first version was no faster than scalar code. The method exceeded the compiler's inlining limit, so vectors were created as objects. Split into three short passes, classification became 3.3 times faster.

## What did not help

- A vector scan for the lowest merge was slightly slower.
- A vector copy of the input gained at most 2%.
- Finding pieces in batches before looking them up was 9 to 30% slower.
- Starting the table of recent pieces with the whole vocabulary gained nothing and needed four times the memory.
- Long runs of only symbols, spaces or one repeated pattern are no faster than before.

## Credit

Gigatoken (Marcel Rød, MIT) and Hugging Face Tokenizers 1.0 (Apache 2.0) published the main ideas: boundary masks, packed keys with IDs beside them, a table of recent pieces, and merge order packed with the merged ID. The shared word table and the one-multiply hash tried on 17 December follow tuetoken (Vadim Borisov, MIT). The code was written for Burr.

## What it changes for EI and NNJava

**EI replies will not feel faster.** EI 0.3.0 takes 5.77 seconds to its first token at 4K and 74.8 seconds at 32K. Its original tokenizer accounts for about 0.7 and 7 milliseconds of that, roughly 0.01%. The GPU does the rest. Burr's value to EI is one shared, checked tokenizer.

**NNJava has much more to gain.** Its own tokenizer encodes about 0.11 MB per second, or 130 milliseconds for a 14 KB document. One gigabyte of training text would take about 2.5 hours on one thread. Each corpus is encoded once and then read from disk, so this is a preparation cost.

Most of that time comes from one line. `BytePairTokenizer` stores its merge table with `Map.copyOf`. The key joins two token IDs, and Java's hash for that key keeps only a mix of their low bits, so thousands of keys collide. In a scratch copy, the same 80 documents gave identical IDs with each change:

| NNJava tokenizer, SmolLM2 vocabulary | 14 KB document | Speed |
|---|---:|---:|
| Today | 130 ms | 0.11 MB/s |
| Keep the original `HashMap` | 1.8 ms | 7.9 MB/s |
| Keep `Map.copyOf` and spread the key | 1.3 ms | 11.2 MB/s |

New Burr takes 0.058 ms on similar documents, but with the Llama 3.1 vocabulary, so the two are not a direct comparison. NNJava itself has not been changed.

**Burr and EI use the same weak key.** Burr 0.1.0 and EI's `LlamaTokenizer` keep theirs in a `HashMap`, which copes far better. Llama 3.1's 280,147 merge rules give only 87,451 different hash values. A lookup took about 78 nanoseconds, against 21 with the key spread. The same rules in `Map.copyOf` took over 300,000. The new encoder spreads its keys, so it does not have this problem.

**The fast figures depend on remembering text.** Each encoder keeps a table of recent pieces between requests. [Burr's prior art notes](Burr-Tokenization-Prior-Art.md) say text from prompts must stay within its session, and that one table per thread does not separate users. EI must therefore clear the table between sessions, keep one per session, or turn it off. NNJava encodes its own corpus and has no such limit. This trial on development documents shows the cost of turning it off, in microseconds.

| New Burr, Vector API path | 4K repeated | 4K new text | 32K repeated | 32K new text |
|---|---:|---:|---:|---:|
| Remembers pieces between requests | 19 | 73 | 156 | 545 |
| Remembers nothing | 90 | 118 | 507 | 902 |

The Mac was busier during this trial, so compare its rows only with each other.

## What could come next

The first two are done on the library's local branch. The rest are estimates and have not been tested.

1. **Share the vocabulary.** Done. All encoders of one `Tokenizer` use the same copy.
2. **Move it into the library.** Done, and safe to share between threads. EI's 0.4.0 branch already sends every encode through Burr's public `Tokenizer`, so EI needs little more than a new version. NNJava also needs a SmolLM2 or GPT-2 definition, because Burr supports only the Llama 3.1 one.
3. **Encode only what is new.** In a long conversation EI could keep the IDs of earlier turns and encode the last message alone. This belongs with reuse of the GPU's work on earlier turns, which would save far more time. It needs care where old and new text join.
4. **Merge less.** Timed on its own, the merge loop is about a third of the time on 4K new text. An earlier draft said 40%. Halving it would bring 4K new text to about 49 microseconds, still behind Gigatoken. One candidate builds the answer from longest matches and checks each join, which avoids most steps. It must be shown to give identical IDs.
5. **Handle other languages in the fast path.** Text outside ASCII falls back to general rules. Chinese and Russian are 8 and 4 times faster than before, and could improve further.
6. **Use more cores for NNJava.** Four threads gave 2.9 times the speed of one. A bulk interface that hands whole files to workers is the natural next design, with one word table shared between them. A trial of that table is described below.
7. **Start faster.** Java needs a warm-up: at the shorter one, 4K new text took 69 microseconds instead of 62. The ahead-of-time profile cache in JDK 25 may shorten this.
8. **Use wider vectors.** The kernel uses 128-bit vectors to suit Apple processors. Intel and AMD servers may gain from 256 or 512 bits.

## Where Burr stands

Gigatoken remains faster than Burr in every trial here. Its lead is smaller than the gap this work closed.

Gigatoken is also not a settled first place. In Hugging Face's [tokbench](https://github.com/huggingface/tokbench), it led Hugging Face's new engine by 1.26 times on English and lost on Chinese, 90 to 112 MB per second. [tuetoken](https://github.com/tuetoken-org/tuetoken), a newer Rust library, was faster than Gigatoken in every trial below.

The searches for this note found no faster Java tokenizer and no other Java tokenizer that uses the Vector API. That is not proof that none exists.

## tuetoken, tested 17 December

tuetoken 0.1.13 returned llama.cpp's IDs for the same pinned cases, planned cases, prompts and new documents as the other libraries. These are medians of five fresh processes on a Mac in normal use, one thread, in microseconds per request.

| Encoder | 4K repeated | 4K new text | 32K repeated | 32K new text |
|---|---:|---:|---:|---:|
| tuetoken 0.1.13 | 11 | 37 | 88 | 305 |
| Gigatoken 0.11.0 | 13 | 43 | 105 | 353 |
| New Burr, Vector API path | 17 | 58 | 147 | 507 |

For bulk work, both libraries encoded 339 MB of local source code and documents and returned the same 95 million IDs. The table shows GB per second, with medians of three processes. "Later pass" is the fourth pass over the same text.

| 23,752 documents | tuetoken | Gigatoken | Ratio |
|---|---:|---:|---:|
| 1 thread, first pass | 0.86 | 0.63 | 1.4 |
| 1 thread, later pass | 1.25 | 0.90 | 1.4 |
| 16 threads, first pass | 8.3 | 2.7 | 3.0 |
| 16 threads, later pass | 14.0 | 6.7 | 2.1 |

As one large file on 16 threads, tuetoken was 2.1 times faster on the first pass and 2.0 times on a later pass. Its project claims 2.5 and 3.1 times with another vocabulary and 14 threads.

**Why it is faster.** Versions of tuetoken were built with single features removed. All still returned the right IDs.

| Feature removed | Effect |
|---|---|
| One word table shared by all threads | First pass 1.6 times slower on 12 threads. No real change on later passes |
| Room for the word table to grow past 2 MB | New text 18 to 20% slower |
| Filters that skip pairs that cannot merge | New text 2 to 4% slower |
| Prefetching table entries | 2 to 4% slower on single requests, 10% on 16 threads |
| Shortcut for merges certain to happen | 1% or less |
| Direct grid for the commonest merges | 1% or less |
| The last four together | New text 12 to 13% slower, close to Gigatoken |

Gigatoken gives each thread its own table, so every thread learns the same words again. It also kept only about 9 of 16 cores busy on the first pass, against 15 for tuetoken.

**What this means for Burr.** A larger word table did not reliably help Burr, which already replaces old entries. Java cannot issue prefetch instructions, but that explains only a few percent. The next section tries its ideas in Burr.

## tuetoken's ideas, tried in Burr

Each idea was written for a trial copy of Burr's encoder. The benchmarked files did not change. Two ideas helped.

| Idea | Result in Burr |
|---|---|
| Hash with one multiplication instead of two | **Kept.** Repeated text 5 to 7% faster. New text ranged from 1% slower to 5% faster, which is within the noise |
| One word table shared by all threads | **Kept for bulk work only.** See below |
| Skip filter for pairs that cannot merge | Three forms, none faster |
| Scan only the pairs that can still merge | Slower |
| Copy IDs without unpacking them | No clear gain |
| Separate table for pieces of 16 to 31 bytes | No clear gain for single requests. Used inside the shared table |
| Find pieces in fixed 64-byte blocks | 5 to 19% slower, in two forms |

Holding the pending merges in vector registers, which is not a tuetoken idea, made no clear difference either. The grid for common merges was not built. Merge-table lookups took 10.5 nanoseconds at 8 MB and 8.8 at 2 MB, so a smaller table has little to offer.

**Single requests.** Medians of five fresh processes, in microseconds. The two figures are from two runs.

| Encoder | 4K repeated | 4K new text | 32K repeated | 32K new text |
|---|---:|---:|---:|---:|
| Burr, as benchmarked | 17.7, 18.0 | 61, 63 | 157, 157 | 559, 567 |
| With the one-multiply hash | 16.7, 16.8 | 62, 63 | 148, 148 | 550, 539 |
| With the hash and the shared table | 16.6, 16.9 | 65, 67 | 149, 149 | 587, 600 |
| tuetoken 0.1.13 | 11.6, 11.5 | 40, 41 | 89, 89 | 327, 331 |

**Bulk work.** The same 339 MB as above, in GB per second on later passes. Both Burr versions use the new hash.

| | 1 thread | 16 threads |
|---|---:|---:|
| Each worker alone | 0.33 | 4.2 |
| Shared table, 40 MB | 0.47 | 5.8 |
| tuetoken 0.1.13 | 1.19 | 13.5 |

The 40 MB table makes bulk work about 1.4 times faster. One thread gains as much as sixteen, so the gain comes from keeping more words and not from sharing them. Merges fell from 3.7 million to 0.4 million over four passes. The first pass with empty tables gained less, and those runs varied too much to give a figure. A Java process also spends its very first pass compiling, at 1 to 2 GB per second. The table slows single requests on new text by 5 to 11%, so an inference server should leave it off.

**Checks.** Both kept versions returned the right IDs for the pinned and planned cases, both prompts, the new documents and random text, on the vector and scalar paths. The bulk runs returned the same 95 million IDs as tuetoken. Sixteen threads also filled fresh shared tables at once while 1.47 million results were compared with the reference. A planted fault, which published a word before its IDs, was caught.

**What remains.** tuetoken is still about 1.5 times faster on 4K requests, 1.6 to 1.7 times on 32K requests, and 2.3 to 2.5 times in bulk. On a repeated 4K prompt, Burr's 17 microseconds divide as follows. No single stage explains the gap.

| Stage | Microseconds |
|---|---:|
| Copy the text | 1.4 |
| Classify characters | 1.6 |
| Find where each window starts | 2.9 |
| Find each piece | 2.3 |
| Hash | 2.2 |
| Look up and write IDs | 6.6 |

The last figure is too high. Later checks put it near 5, which leaves about 1.5 microseconds unexplained.

## Now in the library, 17 December

The library's `Tokenizer.encode` forgets everything after each call, so prompts from different users never mix. That made it slower than the remembering encoder. Three changes closed much of the gap. These are medians of ten fresh processes on development documents, in microseconds.

| Library call | Workload | Morning | Afternoon | Time saved |
|---|---|---:|---:|---:|
| `Tokenizer.encode`, remembers nothing | 4K new text | 98 | 62 | 37% |
| | 32K new text | 672 | 500 | 25% |
| | 4K repeated | 66 | 43 | 35% |
| | 32K repeated | 319 | 200 | 37% |
| The same, scalar path | 4K new text | 98 | 71 | 27% |
| | 32K new text | 708 | 572 | 19% |
| `newEncoder()`, remembers words | 4K new text | 56 | 49 | 12% |
| | 32K new text | 423 | 377 | 11% |
| | 4K repeated | 17.2 | 15.6 | 9% |

1. **Merge side by side.** One merge spends most of its time waiting for its own last step. Pieces that need merging now wait in a queue and merge three at a time, so the processor always has other work. The merge rules and their order are unchanged.
2. **Look in the vocabulary first.** Most pieces are whole tokens, so a forgetting call checks their first place in the vocabulary before its own table. That table could then shrink to an eighth.
3. **Merge a long word once per text.** About a fifth of merge steps at 4K, and more at 32K, repeated a long word already seen in the same text.

Allocation per call fell by about 30%. Messages of 20 to 100 characters take about a tenth of a microsecond longer than before, because the queue has to be made.

Several ideas were tried and dropped. A search for the longest token with an exact check of each join was right but no faster. So was guessing the first two tokens. Cutting words at capital letters did save time, but it needs more tables and depends on a property that 111 merge rules break.

**Checks.** The packaged jar returned the right IDs for every pinned and planned case and 1,896 documents, on both paths. A soak test then compared 450,000 real and random texts with the reference encoder, about a billion IDs, with no difference. All 19 faults planted in the new code were caught by the library's own tests.

## Files

- Branch `feature/packed-encoder` at `2e2d35c`, local only: the library that tonight's benchmark times
- `bench/evaluation/java25/PackedEncoder.java`, `VectorPlanes.java` and `PackedParityTest.java`: the earlier research encoder
- `.benchmark-evidence/trial-20261217-library/` holds the afternoon's plan, rules, builds and timings. Git ignores it
- [Benchmark report](../evaluation/Burr-M4-Benchmark-Report-2026-12-16.md) with method and limitations
- `.benchmark-evidence/trial-20261217-tuetoken-ideas/` holds the two kept versions and their bulk and thread tests. Git ignores it
