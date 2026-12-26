# encodeUtf8 for BurrToken 1.1.0: review request

Branch `feature/1.1.0`, commit `0c0bf38`, on top of the 1.0.0 release record. Local only; nothing is published.

## What it adds

- `Tokenizer.encodeUtf8(byte[] input, int offset, int length, EncodeOptions options)` and the same on `TokenEncoder`.
- The IDs are exactly those `encode` returns for the same text as a String, under every option.
- **Malformed UTF-8 (RFC 3629) is refused, never replaced.** The failure is `MALFORMED_INPUT`, positioned at the first byte of the bad sequence and counted from `offset`, in the new unit `UTF8_INDEX`.
- The caller's array is neither changed nor kept. A bad `offset` or `length` throws `IndexOutOfBoundsException`.
- **Llama (`llama-bpe`):** the packed encoder checks UTF-8 while copying the bytes, with ASCII skipped 32 and 8 bytes at a time, and finds control tokens in the bytes. No String is made.
- **Other families:** strict decoding, then the String path. A failure there, such as SmolLM2's missing bytes, is converted to a byte index.

## Changes from the benchmarked X13 prototype

1. The measurement hooks are removed (`x13Packed`, and `load` made package-private).
2. Failures on the decoding path report byte positions. The prototype reported a String index for SmolLM2's missing bytes.
3. `UTF8_INDEX` is the last value of `TokenizerFailure.Unit`, so the existing ordinals are unchanged.
4. The Javadoc is written for release (`@since 1.1.0`).

The byte path's code is otherwise as benchmarked.

## Evidence

- **Unit tests: 36 passed.** The new tests run every way to encode (one call, remembering encoder, shared word table, packed encoders at two table sizes on both paths, and the decoding fallback):
  - 6,000 random texts under five option sets;
  - 20,000 random mixes of valid and broken UTF-8: bad leads, overlong forms, surrogates, values above U+10FFFF, cut-short sequences. Each verdict and position is compared with the JDK's own strict decoder;
  - every place of six inserts within 0–72 bytes of ASCII, covering the 8- and 32-byte block edges;
  - argument checks, 400,001 controls within the time limit, and `clear()` wiping what the byte path filled.
- **llama.cpp b12977, all six families, scalar and vector:** `encodeUtf8` gave 0 differences from the String path on 8,848 encodes each, for one call and the remembering encoder. SmolLM2 refused the same 1,834 texts by default on both paths.
- **Speed:** the scored companion benchmark of 19 December timed the byte path against converting to a String first:
  - 32K: 16.1% faster, clear of noise;
  - 4K: 8.6% faster, within noise;
  - allocation fell from 172 KB to 96 KB per 4K document, and from 1,614 KB to 704 KB per 32K document.

## Questions for review

1. **Fallback rule:** families other than Llama decode first, so they get no speed-up. Is that acceptable for 1.1.0, with byte-level splitting for them later?
2. **Positions on the decoding path:** is converting a UTF-16 index to a byte index right? The alternative is to keep the String path's unit.
3. **Conformance suite:** should `encodeUtf8` be added to the published conformance suite in 1.1.0?
4. **Speed check:** is a speed check of the ported code against the prototype wanted before release, or is the unchanged byte path enough?
