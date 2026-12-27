# Repository Guidelines

## Project Structure

BurrToken (formerly Burr) is a standalone Java 25 tokenizer library. The root `README.md` introduces it, and `AGENTS.md` holds contributor guidance.

| Path | Contents |
| --- | --- |
| `src/main/java/org/dynamisengine/burrtoken/` | The runtime: `Tokenizer`, `TokenizerDefinition`, `TokenEncoder`, `WordTable`, `StreamDecoder`, the packed encoder and its Vector API kernel |
| `src/main/resources/META-INF/` | `NOTICE` and third-party licences packaged in the jar |
| `src/test/java/org/dynamisengine/burrtoken/` | JUnit 5 tests |
| `qualification/` | Release evidence: the T0 reference (`t0`), the scalar contract (`scalar`), the portable conformance suite (`conformance`), the llama.cpp oracle (`oracle`), `release.py` and one record per release under `releases/` |
| `bench/evaluation/` | Benchmark harness and its checks |
| `scripts/stage-release.py` | Builds and stages a release twice from a clean snapshot |
| `docs/` | Concept, design, roadmap, implementation status, evaluation and research notes |

The Maven coordinates are `org.dynamisengine:burrtoken:1.1.0` for the current release. From 1.0.0 the Java package and the automatic module name are `org.dynamisengine.burrtoken`. Burr 0.1.0 (`org.dynamisengine:burr:0.1.0`) and BurrToken 0.2.0 used `org.dynamisengine.burr`. Keep historical coordinates, commands and receipts where they describe those older artifacts. The runtime has no dependencies outside the JDK, and must keep it that way.

Files pinned by `docs/implementation/baseline.sha256` are historical inputs. Do not edit them. Record progress in `docs/implementation/STATUS.md` and the current roadmap, `docs/roadmap/BurrToken-Roadmap.md`.

## Development and Verification

Use JDK 25. From the repository root:

- `./mvnw clean verify` builds the jar in `target/` and runs the tests. Once Maven has cached the build dependencies, `./mvnw -o clean verify` repeats the build offline.
- `shasum -a 256 -c docs/implementation/baseline.sha256` verifies the pinned governing documents.
- Each release record under `qualification/releases/` lists the commands that staged and checked that release.

Before committing, run these commands after staging the intended files:

- `git status --short` lists staged, unstaged, and untracked files so you can check the scope of the change.
- `git diff --cached` shows the exact patch proposed for commit, including newly staged files.
- `git diff --cached --check` checks the staged patch for whitespace errors.

## Style and Testing

Follow the README’s Markdown style with a single `#` title and LF line endings. Use descriptive headings and backticks for commands and paths. Preview edited Markdown and verify any links or command examples. Java sources use four spaces and have no configured formatter. Test classes are named `*Test.java` and mirror the main package under `src/test/java/`. Every token ID must match the pinned llama.cpp reference. Keep scored benchmark results and development trials apart, and label each.

## Commits and Pull Requests

Use a short subject that names the change, such as `Document local setup`. In a pull request, explain what changed, why it matters, and how you verified it. Link a related issue when one exists.

## Recoverable checkpoints for commissioned work

1. **Commit on a dedicated branch.** For each commission that changes repository files, use a dedicated branch for the work. Before handoff, review the diff, stage only the intended files and commit completed work. Preserve unrelated edits and other contributors’ work. Record the base, branch, commit and tree IDs, validation performed and outstanding issues. Read-only work needs no empty commit.

2. **Push a recoverable checkpoint when permitted.** Push the reviewed commit to its dedicated branch on the verified GitHub remote before declaring completion, even while architectural acceptance is pending. Keep unfinished or unaccepted work off default and release branches. A checkpoint grants no merge, release or deployment approval. Check destination visibility, newly reachable history, sensitive material and CI effects before pushing. Respect explicit no-commit or no-push instructions, private work, disabled remotes, protected workloads and repository rules. Do not bypass restrictions through another clone. If publication is restricted, preserve an authorized private recovery copy where possible and report what remains local, unverified or deferred.

3. **Verify recovery independently.** Read back the exact remote ref, fetch it into a fresh independent repository without local object sharing, and compare the fetched commit and root tree IDs with the intended local IDs. Verify that intended files can be restored and disclose any external payloads still required. Record the remote, ref, both IDs, verification time and result in the handoff. A successful push alone is insufficient. Report any mismatch or missing recovery evidence explicitly and withhold a verified-backup claim until resolved.
