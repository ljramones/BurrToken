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
