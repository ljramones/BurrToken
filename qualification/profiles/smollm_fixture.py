"""Build a temporary vocabulary-only SmolLM2 GGUF from the pinned local tokenizer.json."""
import hashlib
import json
from pathlib import Path
import struct
import sys


def string(text):
    data = text.encode()
    return struct.pack("<Q", len(data)) + data


def field(name, tag, data):
    return string(name) + struct.pack("<I", tag) + data


def array(name, tag, rows):
    return field("tokenizer.ggml." + name, 9, struct.pack("<IQ", tag, len(rows)) + b"".join(rows))


raw = Path(sys.argv[1]).read_bytes()
if hashlib.sha256(raw).hexdigest() != "9ca9acddb6525a194ec8ac7a87f24fbba7232a9a15ffa1af0c1224fcd888e47c":
    raise ValueError("Expected the pinned SmolLM2-135M tokenizer.json")
data = json.loads(raw)
model = data["model"]
tokens = sorted(model["vocab"], key=model["vocab"].get)
special = {entry["id"] for entry in data["added_tokens"] if entry["special"]}
fields = [
    field("general.architecture", 8, string("llama")),
    field("general.name", 8, string("SmolLM2-135M tokenizer fixture")),
    field("tokenizer.ggml.model", 8, string("gpt2")),
    field("tokenizer.ggml.pre", 8, string("smollm")),
    array("tokens", 8, list(map(string, tokens))),
    array("token_type", 5, [struct.pack("<i", 3 if i in special else 1) for i in range(len(tokens))]),
    array("merges", 8, list(map(string, model["merges"]))),
]
for key in ("bos", "eos"):
    fields.append(field("tokenizer.ggml." + key + "_token_id", 4,
                        struct.pack("<I", model["vocab"]["<|endoftext|>"])))
blob = b"GGUF" + struct.pack("<IQQ", 3, 0, len(fields)) + b"".join(fields)
with Path(sys.argv[2]).open("xb") as out:
    out.write(blob + b"\0" * (-len(blob) % 32))
