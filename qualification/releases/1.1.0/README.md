# BurrToken 1.1.0 release

Staged on 19 December 2026 from `97ad88060f52a8bc8aa372f02814240481c89837` (tree `3a11ef34cab8917243194d3ce325a122d669b71d`). The reviewed local bytes are in `.release-staging/97ad880/`. The rollback point is 1.0.0, tag `v1.0.0` on `d14cfca`.

| Asset | SHA-256 |
| --- | --- |
| Runtime · `org.dynamisengine:burrtoken:1.1.0`, 101,415 bytes | `faa195cc845f508961c0aeaf57d2b5209e4f1fda65dc4ae8ebce2818f0825692` |
| Test suite · `org.dynamisengine:burrtoken:jar:conformance:1.1.0` | `4114b1fd61af7599e47aeab66417a9fab3b5ceb456d05825276e941b24cfd443` |
| Maven archive · `burrtoken-1.1.0-maven.zip` | `7fb8d8a9aae92e5960237472b07566cd8119bfa285baf3994e5ad27737bf1f5b` |

Temurin 25.0.4, Maven wrapper 3.9.4, Python 3.15.3 and macOS 27.0.1 on an Apple M4 Max. The runtime needs only `java.base`; with `jdk.incubator.vector` it uses the Vector API path. [Notices](../../../src/main/resources/META-INF/NOTICE) · [Licence](../../../LICENSE)

## What changed since 1.0.0

- **`encodeUtf8(byte[] input, int offset, int length, EncodeOptions options)`** on `Tokenizer` and `TokenEncoder`: it returns exactly the IDs `encode` returns for the same text as a String.
  - Malformed UTF-8 (RFC 3629) is refused with `MALFORMED_INPUT`, at the first byte of the bad sequence, counted from `offset`, in the new unit `TokenizerFailure.Unit.UTF8_INDEX`. Other failures with a place, such as a missing byte, are also given in bytes.
  - Only the slice is read. A slice outside the array throws `IndexOutOfBoundsException`, and the caller's array is neither changed nor referenced afterwards.
  - `llama-bpe` encodes the bytes directly. The other families decode them strictly, then take the String path.
- **`clear()` zeroes the buffers** that held text or IDs before releasing them. Buffers outgrown earlier and copies made by the garbage collector are not zeroed; the documentation says so.
- **The public API changed only by additions:** the two `encodeUtf8` methods and `Unit.UTF8_INDEX`, last of the units, so earlier ordinals stay. `encode`, the IDs and the identity strings are unchanged.
- **Conformance suite:** `verifyUtf8` and `Utf8Subject` add byte input. `verify`, `Subject` and the five existing fixture files are byte-identical to 1.0.0's.

**Compatibility caution:** an exhaustive `switch` over `Unit` with no `default` no longer compiles against 1.1.0. A copy compiled against 1.0.0 still runs, and the old API still reports only the old units. It throws `MatchException` only if a byte failure from new code reaches it. Both cases were reproduced, and the README tells callers to add a `default` branch. ExpressoInference (release/0.4.0 and p5x), NNJava, NNJavaBridge and BurrToken itself have no switch over `Unit`. The native C adapter on `feature/native` switches over `Code` only, and prints positions without their unit. That needs attention when native adopts `encodeUtf8`.

## What was checked

| Check | Result |
| --- | --- |
| Clean builds | Two clean offline builds inside staging, plus an independent restaging, gave identical `SHA256SUMS`. The home-path check and the release leak scan passed (0 hits) |
| Classes | The 25 staged classes are byte-identical to those built and tested at this commit |
| Unit tests | 40 passed: `EncoderTest` 23, `ProfileTest` 9, `TokenizerTest` 8 |
| llama.cpp b12977, all six families, scalar and Vector API | 8,848 encodes each: 0 differences from llama.cpp; `encodeUtf8` 0 differences from the String path, one call and remembering encoder; decoding, streaming and token attributes 0 differences. SmolLM2 refused the same 1,834 texts by default on both entry points |
| Conformance on the staged jars | `verify`: 2,660 encodes, 5,320 decodes, 128,256 pieces per mode. `verifyUtf8` through `Tokenizer`, `TokenEncoder` and a shared `WordTable`, on both paths: 2,660 pinned llama.cpp encodes, 3,094 comparisons with the String route, 2,447 refusals at the expected byte and 5 range refusals each |
| Negative controls | The suite refused 5 of 5 faulty byte subjects: replacing malformed bytes, reporting String positions, ignoring the offset, writing into the caller's array and dropping the BOS |
| ExpressoInference qualification (`qualification/release.py`) | Passed on the staged bytes: a fresh oracle identical to the frozen receipt; all 4,224 and 32,896 ledger IDs; identity, ownership and concurrent callers; the packaged replays above; the altered classifier detected; 28 capture files verified. EI and DynamisGPU were read through Git only. [Report](qualification.json) |
| Consumer install | The Maven archive holds exactly the staged jars and the release POM. Installed into an empty repository, it loaded `burrtoken-1.1.0.jar` with the staged hash. `ConsumerSmoke` and both replays passed from the installed jars |
| Compatibility | A consumer compiled against 1.0.0 ran unchanged; 1.0.0's suite adapter passed the 1.1.0 suite |

## Speed

The scored X13 companion benchmark of 19 December measured the prototype of this code, not these classes.

- At 32K, `encodeUtf8` was 16.1% faster than `encode(new String(bytes, UTF_8))`. At 4K the 8.6% difference was too close to call.
- It allocated 44% less at 4K and 56% less at 32K.
- It was 10.4% and 19.9% faster than a strict decoder followed by `encode`.

A short paired check of these classes against that prototype, registered before timing, was prepared and rehearsed. It needs a timing window; its result is recorded below once run.

## Reproduce the staged result

As for [1.0.0](../1.0.0/README.md#reproduce-the-staged-result):

```sh
./mvnw -Dmaven.repo.local="$MAVEN_CACHE" clean verify
python3 -B scripts/stage-release.py \
  --revision 97ad88060f52a8bc8aa372f02814240481c89837 \
  --output "$NEW_STAGE" --maven-cache "$MAVEN_CACHE" --leak-scanner "$LEAK_SCANNER"
cmp qualification/releases/1.1.0/SHA256SUMS "$NEW_STAGE/SHA256SUMS"
```
