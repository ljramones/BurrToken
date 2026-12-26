# Using BurrToken from other languages

Each example opens the tokenizer of a GGUF model file and encodes three texts: plain English, mixed Unicode with code, and a Llama chat header with special tokens. It decodes the IDs back to text and checks that a remembering encoder gives the same IDs. Every example prints the same lines, so `run-all.sh` can compare them with the Java library.

Java programs use the BurrToken jar directly; see the [main README](../README.md#install). Every other language goes through the native library `libburrtoken`; see [native/README.md](../native/README.md).

## Before you start

1. Build the native library: `native/build.sh`, as described in [native/README.md](../native/README.md#build). Add `--vector` for the build with the incubating Vector API.
2. Have a GGUF file whose tokenizer BurrToken supports, such as Llama 3.1 or 3.2, Qwen3 or gpt-oss. Only the tokenizer settings in the file's header are read. No model data is in this repository.

In the commands below, `LIB` is the library's folder, for example `"$PWD/target/native/scalar"`, run from the repository root.

## Run them all

```sh
examples/run-all.sh /path/to/model.gguf            # scalar build
examples/run-all.sh /path/to/model.gguf --vector   # vector build
```

The script builds and runs all five examples, then runs [`native/check/JavaReference.java`](../native/check/JavaReference.java) with the Java library on a JVM. It reports whether each language printed exactly the same lines. It needs a C and C++20 compiler, Python 3, Go, Rust and a Java 25 JDK.

For Llama 3.2, every example prints:

```
definition burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3
path SCALAR
vocabulary 128256 bos 128000 eos 128009
ids 128000 9906 11 1917 0
text Hello, world!
ids 128000 33 8186 3404 10800 1495 1139 4037 29460 25 105180 102158 11 43465 11410 248 222 11 323 2082 1093 865 1447 220 16 26
text BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;
ids 128000 128006 882 128007 271 13347 1070 128009
text user

Hi there
remembering encoder gives the same IDs: yes
```

Decoding leaves out special tokens unless you ask to render them, so the last text loses its chat markers.

## C

[`c/example.c`](c/example.c) uses [`native/include/burrtoken.h`](../native/include/burrtoken.h) directly.

```sh
cc -std=c11 -I native/include examples/c/example.c -L"$LIB" -lburrtoken -Wl,-rpath,"$LIB" -o example
./example /path/to/model.gguf
```

## C++

[`cpp/burrtoken.hpp`](cpp/burrtoken.hpp) is a header-only C++20 wrapper. `Runtime`, `Tokenizer` and `Encoder` close their native objects when destroyed. Failures throw `burrtoken::Error`, and each thread is attached when it first calls.

```cpp
burrtoken::Runtime runtime;
burrtoken::Tokenizer tokenizer = runtime.open_gguf("model.gguf");
std::vector<int32_t> ids = tokenizer.encode("Hello, world!", {.add_bos = true});
std::string text = tokenizer.decode(ids);
```

```sh
c++ -std=c++20 -I native/include examples/cpp/example.cpp -L"$LIB" -lburrtoken -Wl,-rpath,"$LIB" -o example
./example /path/to/model.gguf
```

## Python

[`python/burrtoken.py`](python/burrtoken.py) wraps the library with `ctypes`, so nothing needs installing. It finds the library from its argument, the `BURRTOKEN_LIB` environment variable, or this repository's `target/native/scalar`.

```python
from burrtoken import Library

with Library().open_gguf("model.gguf") as tokenizer:
    ids = tokenizer.encode("Hello, world!", add_bos=True)
    text = tokenizer.decode(ids)
    with tokenizer.new_encoder() as encoder:      # remembers words until cleared
        same = encoder.encode("Hello, world!", add_bos=True) == ids
```

```sh
BURRTOKEN_LIB="$LIB/libburrtoken.dylib" python3 examples/python/example.py /path/to/model.gguf
```

Python threads may share a tokenizer; each thread is attached on its first call.

## Go

[`go/burrtoken`](go/burrtoken/burrtoken.go) is a cgo package. A goroutine can move between operating-system threads, so each call locks its goroutine to the current thread, attaches the thread if needed and calls there. Goroutines may share a tokenizer.

```go
library, _ := burrtoken.Start()
tokenizer, _ := library.OpenGGUF("model.gguf")
defer tokenizer.Close()
ids, _ := tokenizer.Encode("Hello, world!", burrtoken.Options{AddBOS: true})
text, _ := tokenizer.Decode(ids, false)
```

```sh
cd examples/go
CGO_LDFLAGS="-L$LIB -Wl,-rpath,$LIB" go run . /path/to/model.gguf
```

## Rust

[`rust`](rust/src/lib.rs) is a crate with no dependencies. `build.rs` links the library from `BURRTOKEN_LIB_DIR`, or from this repository's `target/native/scalar`. Tokenizers and encoders borrow the `Library`, so the runtime outlives them; they close when dropped.

```rust
let library = burrtoken::Library::start()?;
let tokenizer = library.open_gguf("model.gguf")?;
let ids = tokenizer.encode("Hello, world!", burrtoken::Options { add_bos: true, ..Default::default() })?;
let text = tokenizer.decode(&ids, false)?;
```

```sh
cd examples/rust
BURRTOKEN_LIB_DIR="$LIB" cargo run --release -- /path/to/model.gguf
```

## Shipping a program

On macOS, the examples find the library through an rpath set at link time. A program you distribute should carry `libburrtoken.dylib` with it and set its rpath to that location, for example `@executable_path`. On Linux, use `$ORIGIN` or `LD_LIBRARY_PATH`. Each library file is built for one platform. So far only macOS on Apple silicon has been built and checked.
