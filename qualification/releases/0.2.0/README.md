# BurrToken 0.2.0 release

Staged on 18 December 2026 from `109b7cc5d7a32c46f1d2af27f54f990142a2b183`. The reviewed local bytes are in `.release-staging/109b7cc/`, outside Maven’s clean directory.

| Asset | SHA-256 |
| --- | --- |
| Runtime · `org.dynamisengine:burrtoken:0.2.0` | `db98f01dd057fee509dc39a5b7d60ceb7c496dd16c874e40170af0cff22620bb` |
| Test suite · `org.dynamisengine:burrtoken:jar:conformance:0.2.0` | `6ec359d984ef48b8f7b9b8f884bcf8535e412b725ae4054c9f6093b2cfde19b7` |
| Maven archive · `burrtoken-0.2.0-maven.zip` | `fca78b21ed6c2e188e84644003ada13d8783e2441cecfd94399596ac9437c7cf` |

Temurin 25.0.4, Maven wrapper 3.9.4, Python 3.15.3 and macOS 27.0.1 arm64. The runtime needs only `java.base`. With `jdk.incubator.vector` it uses the Vector API path; without it, the scalar path, with the same IDs. Its automatic module name is still `org.dynamisengine.burr`, and its public API is that of 0.1.0 plus the remembering encoder (`newEncoder`, `TokenEncoder`, `WordTable`) and `encoderPath()`. [Notices](../../../src/main/resources/META-INF/NOTICE) · [Licence](../../../LICENSE)

## What was checked

- Two clean offline builds agreed on all bytes. The tracked-source home-path check and the recursive release leak scan passed. 22 JUnit tests passed.
- The 19 class files are byte-identical to the jar timed on the night of 17 December (SHA-256 `c3432381f491…`, commit `2e2d35c`). Only the manifest and the Maven metadata differ, for the new name and version.
- In that run, the same-prompt half passed 2,660 pinned ID checks before and after timing for every subject, the 124-case replay and the offline evidence check for all 16 timed plans. Results are in the [README](../../../README.md#speed).
- The new-text half of that run was stopped twice by macOS background work (Spotlight indexing, then an XProtect scan) and is to be rerun.
- The full ExpressoInference qualification (`qualification/release.py`) was not run for 0.2.0. EI stays on Burr 0.1.0 for Phase 4 and repeats its gates when it moves to BurrToken.

## Reproduce the staged result

As for [0.1.0](../0.1.0/README.md#reproduce-the-staged-result), with a Maven cache warmed once online:

```sh
./mvnw -Dmaven.repo.local="$MAVEN_CACHE" clean verify
python3 -B scripts/stage-release.py \
  --revision 109b7cc5d7a32c46f1d2af27f54f990142a2b183 \
  --output "$NEW_STAGE" --maven-cache "$MAVEN_CACHE" --leak-scanner "$LEAK_SCANNER"
cmp qualification/releases/0.2.0/SHA256SUMS "$NEW_STAGE/SHA256SUMS"
```
