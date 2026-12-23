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
