"""Write an invented vocabulary-only GGUF for native Unigram correctness checks."""
import struct
import sys
from pathlib import Path


def pack(fmt, *values):
    return struct.pack("<" + fmt, *values)


def string(text):
    data = text.encode()
    return pack("Q", len(data)) + data


def field(key, kind, data):
    return string(key) + pack("I", kind) + data


def array(name, kind, rows):
    return field("tokenizer.ggml." + name, 9, pack("IQ", kind, len(rows)) + b"".join(rows))


tokens = ["<unk>", "<s>", "</s>", "▁", "a", "b", "c", "ab", "bc", "▁a", "▁ab", "abc",
          "<tag>", "x", "xx", "▁x", "▁▁", "é", "中", "🌊", "▁abc", "aa", "aaa"]
types = [2, 3, 3] + [1] * 9 + [4] + [1] * 10
scores = [0, 0, 0, -2, -1, -1, -1, -1, -0.5, -1.2, -3, -4, 0, -1, -1, -1, -2.5, -1, -1, -1, -5, -2, -3]
fields = [
    field("general.architecture", 8, string("t5")),
    field("general.name", 8, string("invented")),
    field("tokenizer.ggml.model", 8, string("t5")),
    array("tokens", 8, list(map(string, tokens))),
    array("scores", 6, [pack("f", x) for x in scores]),
    array("token_type", 5, [pack("i", x) for x in types]),
    field("tokenizer.ggml.add_space_prefix", 7, pack("B", 1)),
    field("tokenizer.ggml.remove_extra_whitespaces", 7, pack("B", 1)),
]
for name, index in [("bos", 1), ("eos", 2), ("unknown", 0)]:
    fields.append(field("tokenizer.ggml." + name + "_token_id", 4, pack("I", index)))
blob = b"GGUF" + pack("IQQ", 3, 0, len(fields)) + b"".join(fields)
with (Path(sys.argv[1]) / "unigram.gguf").open("xb") as output:
    output.write(blob + b"\0" * (-len(blob) % 32))
