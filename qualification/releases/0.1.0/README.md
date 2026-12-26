# Burr 0.1.0 release candidate

Staged on 16 December 2026 from `dd58e7885a6511bd92e77fe58eac11b5e7bacd76`. The reviewed local bytes are in `.release-staging/dd58e78/`, outside Maven’s clean directory. The release decision, publication and independent download are pending.

| Asset | SHA-256 |
| --- | --- |
| Runtime · `org.dynamisengine:burr:0.1.0` | `a27bd38f113a500183d53a5506b68a82712686d3f8ff7f2da7923d47dd7d88d0` |
| Test suite · `org.dynamisengine:burr:jar:conformance:0.1.0` | `cfb707411c291b4dba65e778ebdf7a7576f02e54c6a929f77c34e9b3eb990735` |
| EI installer archive · `burr-0.1.0-maven.zip` | `32ccabd05b37f6970ca77bb275178468d271632363e8372a3076c1c349880e55` |

Temurin 25.0.4, Maven wrapper 3.9.4, Python 3.15.3 and macOS 27.0.1 arm64. The runtime needs only `java.base`, exports automatic module name `org.dynamisengine.burr` and implements the scalar `gpt2/llama-bpe` profile. The application supplies the definition and selects options. Weights, GGUF parsing, prompt preparation, chat templates and model execution belong to consumers. Both jars carry attribution and license texts under `META-INF/`. [Options, bounds and decoder contract](../../scalar/README.md) · [Notices](../../../src/main/resources/META-INF/NOTICE)

## Reproduce the staged result

Run these commands from the repository root. Set the local variables to the inputs identified in the [T0 manifest](../../t0/manifest.json). Use a new directory for `NEW_STAGE` and an existing directory for the report. Warm the Maven cache once using `./mvnw -Dmaven.repo.local="$MAVEN_CACHE" clean verify`. The peer release scanner is identified by hash in [stage.json](stage.json).

```sh
python3 -B scripts/stage-release.py \
  --revision dd58e7885a6511bd92e77fe58eac11b5e7bacd76 \
  --output "$NEW_STAGE" --maven-cache "$MAVEN_CACHE" --leak-scanner "$LEAK_SCANNER"
cmp qualification/releases/0.1.0/SHA256SUMS "$NEW_STAGE/SHA256SUMS"
python3 -B qualification/release.py --stage "$NEW_STAGE" \
  --ei "$EI_REPO" --gpu "$DYNAMISGPU_REPO" --model "$EXPRESSO_GGUF" \
  --fixtures "$EXPRESSO_FIXTURES" --oracle "$ORACLE_DIR" --engine-jar "$EI_JAR" \
  --kernels-jar "$KERNELS_JAR" --maven-cache "$MAVEN_CACHE" --report "$REPORT"
```

Two clean offline builds agreed on all bytes. The tracked-source home-path check and recursive release leak scan passed. The consumer resolved both jars in an empty Maven repository and verified the loaded version. Eight JUnit tests passed. The CPU suite matched 2,660 encodes, 5,320 decodes, 128,256 pieces per display mode, 37,754 streaming comparisons and both complete ledgers. Missing required arguments returned exit 2. Changing one byte in a disposable Maven archive caused checksum verification to fail before installation. [Qualification receipt and negative controls](qualification.json) · [Machine-readable checksums](SHA256SUMS)

## Publication and independent verification

The proposed destination is the `ljramones/Burr` GitHub release `v0.1.0`. After Larry authorizes the exact bytes and source, publish the reviewed commit, tag that commit and upload the two jars, Maven zip and `SHA256SUMS`. For the independent check, start with an empty download directory outside this checkout, compare its inventory against the reviewed copy, then repeat the qualification command above with `--stage "$RESOLVED"` and a new report path.

```sh
gh release download v0.1.0 --repo ljramones/Burr --dir "$RESOLVED"
cmp qualification/releases/0.1.0/SHA256SUMS "$RESOLVED/SHA256SUMS"
(cd "$RESOLVED" && shasum -a 256 -c SHA256SUMS)
cp qualification/releases/0.1.0/stage.json "$RESOLVED/"
```

Record the verified tag commit, actual download URL and new qualification receipt before handing the published pin to EI. The released EI v0.3.0 remains the rollback build during 5x.

## Published

Published on 18 December 2026 as the GitHub release [v0.1.0](https://github.com/ljramones/BurrToken/releases/tag/v0.1.0), with tag `v0.1.0` on `dd58e7885a6511bd92e77fe58eac11b5e7bacd76`. The repository was renamed from `ljramones/Burr` to `ljramones/BurrToken` the same day; the old address redirects. A fresh download into an empty folder gave the reviewed `SHA256SUMS` byte for byte, all three checksums matched, and each asset was identical to the staged copy. The qualification command was not repeated on the download, since its bytes are those qualified on 16 December.
