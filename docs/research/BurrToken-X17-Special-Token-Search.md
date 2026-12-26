# X17: Special-token search shared by the String and UTF-8 entry points

Status: proposed investigation, 18 December 2026. Not started. Separate from the X13 qualification.
Astra proposed it under the name X14. X14 already names the [prepared tokenizer cache](BurrToken-X14-Prepared-Tokenizer-Cache.md), so this note uses X17.

## Finding

The X13 rough timing (18 December, one unscored run, three rounds that agreed within about 2%) included the 665 Llama
conformance inputs with special-token parsing on. These inputs are short: 55 bytes on average.

| Route | µs per call (JVM, vector) |
|---|---:|
| `encode(String)` with special tokens | 20.5 |
| `encodeUtf8(bytes)` with special tokens | 0.9 |

The difference comes from how each route finds special tokens, not from the UTF-8 handling. X13's byte route looks up
candidates in a table indexed by the first two bytes, in the order of the regex alternation (longest first, stable).
The String route costs about 20 µs per call whatever the text length, so it dominates short chat-template calls with
special tokens. EI and Barista make exactly these calls.

## Question

Can `encode(String)` and `encodeUtf8` share one special-token search, so that both entry points get the fast lookup?

## Requirements

- Recognize exactly the same special tokens as now, in the same order, at the same positions, against llama.cpp.
- Treat permitted tokens, control-by-name tokens and ordinary text exactly as now, under every combination of options.
- Keep the IDs of every supported family, and the String route's behaviour on text that is not well-formed.
- Measure short and long inputs, with and without special tokens, on both routes, using the existing benchmark process.

## Checks

- The 665 conformance inputs × 8 options, the 4,424-text corpus for each family, and fuzzing with special-token
  fragments placed at chunk boundaries and next to multi-byte characters.
- First find where the 20 µs goes on the String route (profile first), before changing anything.
