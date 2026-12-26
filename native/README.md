# libburrtoken: BurrToken as a native library

`libburrtoken` is the BurrToken Java library compiled ahead of time with GraalVM Native Image into a shared library with a C interface. Programs in C, C++, Python, Go, Rust or any language that can call C use it without a JVM. It gives exactly the token IDs the Java library gives, because it is the same code.

This is roadmap item T8, started on 18 December 2026 on the 0.3.0 branch. Nothing native has been published; the library is built locally. Only macOS on Apple silicon has been built and checked so far.

## Build

You need GraalVM for JDK 25 with `native-image`. With Homebrew, `brew install graalvm` installs the Community Edition. Then:

```sh
export GRAALVM_HOME="$(brew --prefix graalvm)/libexec/graalvm.jdk/Contents/Home"
native/build.sh            # scalar encoder (default)
native/build.sh --vector   # with the incubating Vector API
native/build.sh -O2        # another optimization level: -Ob, -O1, -O2 or -O3 (default -O3)
```

The script builds the Java library from this checkout, compiles the C entry points in `native/src` and runs `native-image --shared -O3`. The result goes to `target/native/scalar/` or `target/native/vector/`:

| File | What it is |
| --- | --- |
| `libburrtoken.dylib` (`.so` on Linux) | The library, about 19 MB (scalar) or 21 MB (vector) |
| `burrtoken.h` | The public header, a copy of [`include/burrtoken.h`](include/burrtoken.h) |
| `libburrtoken.h`, `graal_isolate.h` and their `_dynamic` variants | Headers that Native Image generates; the build checks that `burrtoken.h` agrees with them |
| `build-info.txt` | The `native-image --version` output, the source revision, `NATIVE_IMAGE_OPTIONS` and the exact command |

Extra `native-image` options can be passed in `NATIVE_IMAGE_OPTIONS`. The build targets the portable `armv8.1-a` CPU level. `-march=native` made no measurable difference here. On macOS the library is named `@rpath/libburrtoken.dylib`, so a program finds it through its own rpath.

In GraalVM CE 25.0.5.1, `-O3` is clearly faster than the default `-O2`, and it makes the library larger (13.1 MB scalar at `-O2`):

| Build | `-O2` | `-O3` |
| --- | --- | --- |
| Scalar, encode | 228 µs | 186 µs |
| Vector before the fix below, encode | 2,830 µs | 590 µs |

### The Vector API flag

`--vector` adds the `jdk.incubator.vector` module and Native Image's `-H:+VectorAPISupport`. The library then uses BurrToken's vector encoder, and `burr_encoder_path` reports `BURR_PATH_VECTOR`. Without the flag the module is absent, and the library uses the scalar encoder, as the Java library does on a JVM started without the module.

The vector build gives the same IDs as the scalar build and is now slightly faster, 182 µs against 186 µs per encode. The scalar build stays the default because the Vector API is still incubating and the vector build is larger, 21 MB against 19 MB.

At first the vector build was about 3 times slower than scalar, at 590 µs. The disassembly showed why. Native Image did not inline three small helpers in `VectorPlanes.trade` (`load`, `up` and `down`), each one line long. A vector that crosses a call that was not inlined is allocated on the heap and loses its exact type. So inside `trade`, every vector operation ran as a library call rather than as instructions:

| `VectorPlanes.trade` | Instructions | NEON instructions | Calls |
| --- | --- | --- | --- |
| With the three helpers | 5,728 | 45 | 283, including 48 to `VectorSupport.binaryOp` |
| Helpers written out in place | 344 | 104 | 10, none to `VectorSupport` |

Writing the helpers out in place fixed this. On a JVM the change makes no difference, because HotSpot inlines them; before and after it, vector encodes took 61 µs and scalar 71 µs. The fix does not depend on the optimization level: these builds already used `-O2` or `-O3`, not `-Ob`. To reproduce the disassembly, keep the function names with `NATIVE_IMAGE_OPTIONS="-H:+UnlockExperimentalVMOptions -H:-DeleteLocalSymbols"`, then run `objdump -d --disassemble-symbols=<name>`.

#### GraalVM 25.7.0-dev

The 25.7 compiler changelog lists Vector API support for economy compilation (`-Ob`) on AArch64 (GR-81861). On 18 December, the development build `25.7.0-dev-20261218_0205` was compared with 25.6.5.1. Both used the same sources and options, and every library passed the conformance replay before timing. The figures are encode medians for the 32 KB text, three alternating rounds:

| Build | 25.6.5.1 | 25.7.0-dev |
| --- | --- | --- |
| Scalar, `-O3` | 186 µs | 183 µs |
| Vector, `-O3` | 182 µs | 180 µs |
| Vector, `-O3`, before the fix above | 589 µs | 583 µs |
| Scalar, `-Ob` | 251 µs | 251 µs |
| Vector, `-Ob` | 4,585 µs | 3,109 µs |

- At `-O3`, 25.7 makes little difference, and the generated `VectorPlanes` code is the same.
- 25.7 does not inline the helpers by itself: before the fix, `trade` still makes 104 `VectorSupport` calls. The fix in the source is still needed.
- At `-Ob`, the 25.7 change is visible. `trade`, `join` and `least` now compile to NEON instructions, where 25.6.5.1 used none. `flags` still calls `VectorSupport`. Even so, `-Ob` stays far slower than `-O3` and is meant only for quick development builds.

Homebrew 25.6.5.1 remains the baseline. 25.7 is due for release on 26 January 2027.

## Use

```c
#include "burrtoken.h"

burr_thread *thread = burr_start();
burr_tokenizer tokenizer;
if (burr_open_gguf(thread, "model.gguf", NULL, &tokenizer) != BURR_OK) { /* burr_last_error explains */ }

const char *text = "Hello, world!";
int64_t length = strlen(text), count;
int32_t ids[64];   /* length + 2 is always enough */
burr_encode(thread, tokenizer, text, length, BURR_ADD_BOS, ids, 64, &count);

burr_close(thread, tokenizer);
burr_stop(thread);
```

Compile with `-I native/include` and link with `-L target/native/scalar -lburrtoken`. On macOS, also add `-Wl,-rpath,<that folder>`, or put the library next to your program.

The header documents every function. In short:

- **Tokenizers** come from GGUF files. `burr_open_gguf` reads only the tokenizer settings in the file's header, never the weights. It accepts the byte-level BPE tokenizers BurrToken supports: Llama 3.1 and 3.2, and on this branch also GPT-2, SmolLM, Qwen 2 and 3, and gpt-oss. Others are refused with `BURR_UNSUPPORTED`; Gemma's SentencePiece tokenizer is one. Pass the expected definition ID to refuse any other definition. Llama 3.1 and 3.2 have the qualified ID `burr.llama31-bpe.v1:18dce9a1…`.
- **Encoding.** `burr_encode` keeps nothing between calls. A remembering encoder from `burr_encoder_new` remembers words until `burr_encoder_clear` or `burr_encoder_free`. It gives the same IDs and is faster when texts repeat. Flags: `BURR_ADD_BOS`, `BURR_PARSE_SPECIAL`, `BURR_SKIP_MISSING_BYTES`.
- **Decoding.** `burr_decode` returns UTF-8 text with the tokenizer's space clean-up. `burr_token_bytes` returns one token's exact bytes, which suits streaming. `BURR_RENDER_SPECIAL` includes special tokens' text.
- **Buffers belong to the caller.** Every output call stores the size it needs first. If the buffer is too small, it returns `BURR_BUFFER_TOO_SMALL` and writes nothing else.
- **Errors.** Every function returns a status code; a Java exception never reaches the caller. `burr_last_error` gives the message of the calling thread's last failure. Input text must be valid UTF-8, or the call returns `BURR_MALFORMED_INPUT` with the byte offset.
- **Threads.** `burr_start` creates the runtime once. Any other thread gets its own context with `burr_attach(burr_runtime_of(thread))`, or `burr_current_thread`. A tokenizer may be used from any number of threads at once. Calls on one encoder run one at a time.
- **Handles** are numbers in a table. A closed or invented handle is refused with `BURR_INVALID_ARGUMENT`; it is never followed as a pointer.

Not yet exposed: shared word tables (`WordTable`), the streaming decoder object and tokenizers built from arrays rather than a GGUF file.

For complete programs in each language, see [`examples/`](../examples/README.md).

## Checks

| Check | Command | Result on 18 December 2026 |
| --- | --- | --- |
| Llama 3.1 conformance replay through the C interface: 2,660 encodes against llama.cpp digests (also through a remembering encoder), 5,320 decodes, all 128,256 token byte strings in both modes and every end-of-generation flag | `native/check/check-all.sh MODEL.gguf burrtoken-0.2.0-conformance.jar [--vector]` | Passed, scalar and vector, Llama 3.2 1B and Llama 3.1 8B files |
| 16 threads × 400 rounds sharing one tokenizer and one encoder, each also with its own encoder | same script | 0 failures, scalar and vector |
| 159 truncated and 301 corrupted GGUF headers; bad handles, flags, lengths, UTF-8 and IDs | same script | No crash; each refused with its documented status |
| Every example's output equal to the Java library's on a JVM | `examples/run-all.sh MODEL.gguf [--vector]` | Equal in C, C++, Python, Go and Rust for Llama 3.2, Qwen3 and gpt-oss (scalar), and Llama 3.2 (vector) |

The conformance jar is attached to the [0.2.0 release](https://github.com/ljramones/BurrToken/releases/tag/v0.2.0). Toolchain for these results:
- GraalVM CE 25.0.5.1 (Homebrew `graalvm` 25.6.5.1);
- Apple clang 21;
- Python 3.15;
- Go 1.27.5;
- Rust 1.100.1;
- Temurin 25.0.4 for the Java comparison;
- macOS 27 on an M4 Max.

## Speed: a rough development check, not a benchmark

This was measured on 18 December 2026 on the M4 Max while other work was running. Each figure is the median of 400 encodes of one 32 KB English text, one thread, using the Llama 3.2 tokenizer and the 0.3.0 development sources, after the vector fix above. The JVM figures follow 3,000 warm-up encodes. Treat the numbers only as a rough guide; T8.5 will measure under the benchmark protocol.

| Build | Runtime start | First encode | Encode, steady | Remembering encoder | Encode, mean over 1 s |
| --- | --- | --- | --- | --- | --- |
| Native scalar, `-O3` | under 1 ms | 0.3 ms | 185 µs | 152 µs | 192 µs |
| Native vector, `-O3` | under 1 ms | 0.3 ms | 181 µs | 149 µs | 188 µs |
| JVM (Temurin 25), scalar | JVM start not measured | 4 ms | 71 µs | 44 µs | not measured |
| JVM (Temurin 25), vector | JVM start not measured | 70 ms | 61 µs | 35 µs | not measured |

Reading the tokenizer from the GGUF file took 0.26 to 0.3 s in every build.

What this shows so far:
- The native library starts at once and needs no warm-up.
- Once warm, a long-running JVM process is still about 2.5 to 4.5 times faster per encode.
- The native vector build is now as fast as the native scalar build, slightly ahead.
- An encode allocates about 0.3 MB for a 32 KB text, so the native library collects a young generation about every 30 ms. The first few collections pause for about 11 ms, while the tokenizer's tables are copied to the old generation. Later ones pause for under 0.1 ms, so the mean over one second is only about 4% above the median. Reducing that allocation is a T8.2 task.

GraalVM Community Edition has no profile-guided optimization, which may account for part of the gap.

## Layout

| Path | Contents |
| --- | --- |
| `include/burrtoken.h` | The public C interface, ABI version 1 |
| `src/org/dynamisengine/burr/cabi/BurrC.java` | The C entry points |
| `src/org/dynamisengine/burr/cabi/GgufTokenizer.java` | The GGUF tokenizer reader, with every length checked |
| `build.sh` | The build |
| `check/` | The checks above, and `JavaReference.java`, which prints the examples' output from the Java library |

The Java library itself is unchanged and keeps its rule of no runtime dependencies. The native-image API is used only here, and it comes from GraalVM at build time.
