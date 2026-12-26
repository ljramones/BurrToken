# X14 · A locally persisted, prepared-tokenizer cache

Status: research candidate, design only. Nothing is implemented. Recorded on 18 December 2026 after X12.

## Why

Opening a tokenizer took about 0.3 s in every X12 arm, HotSpot included:

| Step | Time |
| --- | --- |
| Reading the tokenizer settings from the GGUF file | about 50 ms |
| `Tokenizer.prepare`, building the tables | about 250 ms |

Native Image starts in under 1 ms, so for a short-lived native process the open is nearly all of its start-up cost. Building the prepared tables into the library at image build time would remove it. That would also put vocabulary data inside a binary, though, so such a build could never be published. A cache made on the user's own machine, from the user's own model file, avoids that.

## First step: measure where `prepare` spends its time

Before designing a file format, profile `prepare` on Llama 3.2, Qwen3 and gpt-oss. If most of the 250 ms is avoidable work, such as hashing, sorting or boxing in `HashMap`s, then making `prepare` faster may be simpler than a cache. It would also help every user, cached or not. X14 should go ahead only for the part that remains.

## What the cache holds

The cache holds only tables derived from the tokenizer definition:
- the packed vocabulary;
- the merge tables;
- the control-token lists;
- the general encoder's tables.

It never holds anything learnt from text. A remembering encoder's words and a `WordTable` built from user text stay in memory only.

## Key

A cache entry is used only when all of these match:
- the definition identity, `definitionId()`, which covers the schema and the digest of the effective definition;
- a cache schema version, raised whenever the layout or the meaning of a table changes;
- the BurrToken version and build revision, at least at first; this can be relaxed later to the cache schema alone;
- the byte order and the reference width of the runtime that wrote the file.

To skip the 50 ms GGUF read as well, a second index maps a fingerprint of the file's tokenizer section to a definition identity. The fingerprint is a hash of the raw bytes of the tokenizer key-value section, not the path or modification time. Hashing about 8 MB costs a few milliseconds, against about 50 ms for parsing it.

## File format and loading

- One file per entry, written to a temporary name, flushed and renamed into place. Readers never see a partial file.
- A fixed little-endian header holds:
  - a magic number;
  - the cache schema;
  - the BurrToken version and revision;
  - the definition identity;
  - a table of sections, each with its offset and length;
  - a checksum per section.
- Loading maps the file read-only. Phase 1 copies each section into the existing Java arrays; a bulk copy of tens of MB takes milliseconds.
- Phase 2, optional, keeps the tables in a `MemorySegment` over the mapping, with no copy. That is a larger change to the encoder's data structures.

## Integrity and safety

A cache file is untrusted input, because another process can write it. So:
- Verify each section's checksum. CRC32C is hardware-accelerated; a full SHA-256 would eat much of the saving.
- Check the structure: every size is consistent, and every index is in range before it is used, as for the GGUF reader.
- Any failure means the file is ignored and the tokenizer is prepared from the definition, as without a cache. It never crashes and never falls back to partial data.
- The cache directory belongs to the user and has mode 0700. Refuse symbolic links and files owned by another user.
- Default location: `~/Library/Caches/BurrToken` on macOS, `$XDG_CACHE_HOME/burrtoken` on Linux. An explicit option can replace it.
- The cache is opt-in at first, through a Java option and a C flag or function such as `burr_open_gguf_cached`.
- Cap the total size, and remove the oldest entries beyond it.

## Licensing note

The cache contains data derived from the model's vocabulary. It is made locally from a file the user already has, and BurrToken never distributes it. The documentation must say that a cache directory is not to be published or shipped with an application.

## How X14 would be checked

- Correctness:
  - A tokenizer loaded from the cache must give exactly the IDs of one prepared directly: the Llama 3.1 conformance suite, and the llama.cpp family comparison for all six families.
  - Fuzzed, truncated and stale cache files must all be refused, with the tokenizer then prepared normally.
- Timing, under the benchmark protocol:
  - open with no cache, with a warm cache and with a cold cache, on the JVM and natively;
  - the cache file size, and the checksum and validation time.
- Concurrency: two processes preparing the same definition at once, with no corrupted entry.
