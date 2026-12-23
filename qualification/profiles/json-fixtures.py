"""Write tiny, invented tokenizer.json inputs for offline compatibility checks."""
import json
import sys
from pathlib import Path


def write(name, controls, model, pre, decoder, normalizer=None):
    added = [dict(id=i, content=text, special=True, lstrip=False, rstrip=False,
                  single_word=False, normalized=False) for i, text in enumerate(controls)]
    root = dict(version="1.0", model=model, pre_tokenizer=pre, decoder=decoder,
                normalizer=normalizer, added_tokens=added, truncation=None, padding=None, post_processor=None)
    (Path(sys.argv[1]) / (name + ".json")).write_text(json.dumps(root), encoding="utf-8")


bert = ["[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]"]
words = bert + ["hello", "##s", "cafe", "!", "中", "a", "##a", "world", "##ly"]
write("bert", bert, dict(type="WordPiece", unk_token="[UNK]", continuing_subword_prefix="##",
      max_input_chars_per_word=100, vocab={s: i for i, s in enumerate(words)}),
      dict(type="BertPreTokenizer"), dict(type="WordPiece", prefix="##", cleanup=True),
      dict(type="BertNormalizer", clean_text=True, lowercase=True, handle_chinese_chars=True, strip_accents=None))

special = ["<unk>", "<s>", "</s>"]
meta = dict(type="Metaspace", replacement="▁", prepend_scheme="always", split=True)
write("unigram", special, dict(type="Unigram", unk_id=0, byte_fallback=False,
      vocab=[[s, 0.0] for s in special] + [["▁", -1.0], ["a", -2.0], ["▁a", -1.0], ["b", -1.0]]), meta, meta)

byte = dict(type="ByteLevel", add_prefix_space=False, use_regex=True, trim_offsets=True)
visible = [b for b in range(256) if 33 <= b <= 126 or 161 <= b <= 172 or 174 <= b]
pieces = [chr(b) for b in visible] + [chr(256 + i) for i in range(256 - len(visible))]
pieces += ["he", "hel", "hell", "hello"]
write("byte", [], dict(type="BPE", vocab={s: i for i, s in enumerate(pieces)},
      merges=[["h", "e"], ["he", "l"], ["hel", "l"], ["hell", "o"]], ignore_merges=False,
      byte_fallback=False, fuse_unk=False, dropout=None, unk_token=None, continuing_subword_prefix=None,
      end_of_word_suffix=None), byte, byte)

qwen = (r"(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\r\n\p{L}\p{N}]?\p{L}+|\p{N}|"
        r" ?[^\s\p{L}\p{N}]+[\r\n]*|\s*[\r\n]+|\s+(?!\S)|\s+")
tekken = (r"[^\r\n\p{L}\p{N}]?[\p{Lu}\p{Lt}\p{Lm}\p{Lo}\p{M}]*[\p{Ll}\p{Lm}\p{Lo}\p{M}]+|"
          r"[^\r\n\p{L}\p{N}]?[\p{Lu}\p{Lt}\p{Lm}\p{Lo}\p{M}]+[\p{Ll}\p{Lm}\p{Lo}\p{M}]*|"
          r"\p{N}| ?[^\s\p{L}\p{M}\p{N}]+[\r\n/]*|\s*[\r\n]+|\s+(?!\S)|\s+")
for name, regex, controls in [("qwen", qwen, ["<|endoftext|>", "<|im_start|>", "<|im_end|>"]),
                               ("tekken", tekken, ["<unk>", "<s>", "</s>"])]:
    split = dict(type="Split", pattern={"Regex": regex}, behavior="Isolated", invert=False)
    sequence = dict(type="Sequence", pretokenizers=[split, dict(byte, use_regex=False)])
    vocab = controls + pieces + ["12", "aB", "Ba", "Ġa", "Ã©", "AB", "abc"]
    model = dict(type="BPE", vocab={s: i for i, s in enumerate(vocab)},
          merges=[["h", "e"], ["he", "l"], ["hel", "l"], ["hell", "o"], ["1", "2"],
                  ["a", "B"], ["B", "a"], ["Ġ", "a"], ["Ã", "©"], ["A", "B"]],
          ignore_merges=name == "tekken", byte_fallback=False, fuse_unk=False)
    write(name, controls, model, sequence, byte, dict(type="NFC") if name == "qwen" else None)
    if name == "qwen":
        for form in ("NFD", "NFKC", "NFKD"):
            write(form, controls, model, sequence, byte, dict(type=form))

controls = ["<pad>", "<eos>", "<bos>", "<unk>"]
vocab = controls + [f"<0x{i:02X}>" for i in range(256)] + ["▁", "a", "b", "▁a", "ab", "\n", "\na"]
replace = dict(type="Replace", pattern={"String": " "}, content="▁")
decoder = dict(type="Sequence", decoders=[dict(type="Replace", pattern={"String": "▁"}, content=" "),
                                          dict(type="ByteFallback"), dict(type="Fuse")])
write("gemma", controls, dict(type="BPE", vocab={s: i for i, s in enumerate(vocab)},
      merges=[["▁", "a"], ["a", "b"], ["\n", "a"]], ignore_merges=False, byte_fallback=True,
      fuse_unk=True, unk_token="<unk>"), None, decoder, replace)
