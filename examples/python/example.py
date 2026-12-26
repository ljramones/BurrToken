"""BurrToken from Python: encode and decode three texts with the tokenizer of a GGUF file.

    BURRTOKEN_LIB=/path/to/libburrtoken.dylib python3 example.py model.gguf
"""

import sys

from burrtoken import Library

TEXTS = [
    "Hello, world!",
    "BurrToken turns text into token IDs: 日本語, emoji 🚀, and code like x += 1;",
    "<|start_header_id|>user<|end_header_id|>\n\nHi there<|eot_id|>",
]


def main(model):
    library = Library()
    with library.open_gguf(model) as tokenizer, tokenizer.new_encoder() as encoder:
        bos, eos = tokenizer.special_tokens
        print(f"definition {tokenizer.definition_id}")
        print(f"path {tokenizer.encoder_path}")
        print(f"vocabulary {tokenizer.vocabulary_size} bos {bos} eos {eos}")
        same = True
        for text in TEXTS:
            ids = tokenizer.encode(text, add_bos=True, parse_special=True)
            same &= encoder.encode(text, add_bos=True, parse_special=True) == ids
            print("ids " + " ".join(map(str, ids)))
            print("text " + tokenizer.decode(ids))
        print(f"remembering encoder gives the same IDs: {'yes' if same else 'no'}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("usage: example.py model.gguf")
    main(sys.argv[1])
