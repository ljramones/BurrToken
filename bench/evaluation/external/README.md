# External tokenizers

These adapters run other tokenizers against the Llama 3.1 vocabulary that Burr uses, so their speed can be compared on equal output. Burr itself never depends on them. Libraries, converted vocabulary and texts stay in the ignored `.benchmark-evidence` folder.

| Tokenizer | Version | Route | Source revision |
| --- | --- | --- | --- |
| ExpressoInference original | 0.3.0 | Java, `LlamaTokenizer.encode` | `v0.3.0` release jar |
| JTokkit | 1.1.0 | Java, `encodeOrdinary` copied to `int[]` | `4c98bebbbc28` |
| tiktoken | 0.14.0 | Python binding to a list | `4e71bbe0c078` |
| Hugging Face Tokenizers | 1.0.0 | Python binding to a list | `e052d36970e8` |
| Gigatoken | 0.11.0 | Python binding to a numpy array | No matching source tag found |
| tuetoken | 0.1.13 | Python binding to an array | `3fbcf665` |

## Correctness

Each tokenizer does its own splitting and merging. All six returned llama.cpp's exact IDs on 2,660 pinned cases, 124 planned cases, both benchmark prompts and 1,152 local documents, before and after warm-up. Changing the digit rule to one digit at a time makes JTokkit, tiktoken, Hugging Face, Gigatoken and tuetoken fail, which shows the check has teeth.

`definition.py` converts the vocabulary from the pinned GGUF. GGUF ranks pairs of pieces, while tiktoken and JTokkit rank joined bytes. The script proves the two agree for this model: merge priority follows ID order, and every possible split of a piece into two known pieces is a listed merge.

- JTokkit cannot emit control IDs through its public API. The adapter inserts them in the control fixtures only, which are never timed.
- Gigatoken always recognizes control markers. Ordinary text goes through a second instance loaded without them.
- Hugging Face 1.0.0 treated a digit rule of `{1,2}` as `{1,3}`. Llama uses `{1,3}`, so these results are unaffected.
- tuetoken runs in a macOS sandbox (`tuetoken.sb`) with no network, and it can write only to the kit folder. Its wheel has SHA-256 `48ffee49b7d4c170bb68848c6a6f03299b775aaa697d582d89dd8a063740dd8a`.

## Workloads

Hugging Face, Gigatoken and tuetoken remember words they have already encoded, so repeating one prompt flatters them. Each tokenizer is therefore timed twice.

| Workload | Text |
| --- | --- |
| Same prompt | The 4K and 32K prompts from the first report, repeated |
| New text | Local documents of 14 KB and 116 KB, half prose and half Java, each scored once per process |

`unseen.py` builds the documents from local repositories. It skips anything that shares more than a tenth of its lines with a prompt or an earlier file. Every process times the same documents in the same order.

Every worker uses one thread. The Python times include the cost of returning IDs to Python.
