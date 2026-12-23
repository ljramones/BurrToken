"""Run from the repository root with an installed tokenizers library and optional local Llama 3 JSON."""
import base64
import os
import random
import subprocess
import sys
import tempfile
from pathlib import Path

from tokenizers import Tokenizer


def replay(path, pieces, count, experimental):
    model = Tokenizer.from_file(str(path))
    if hasattr(model, "compile"):
        model = model.compile()
    rng = random.Random(17)
    rows = tmp / "reference"
    with rows.open("w", encoding="ascii") as output:
        for i in range(count):
            if count == 500:
                text = "a" * 101 if i == 0 else "".join(rng.choices(pieces, k=(i - 1) % 15))
            else:
                text = "".join(rng.choices(pieces, k=i % 25))
            ids = model.encode(text, add_special_tokens=False).ids
            print(base64.b64encode(text.encode()).decode() + ":" + str(ids), file=output)
    subprocess.run(["java", "-cp", os.pathsep.join([jar, str(tmp)]), "org.dynamisengine.burrtoken.JsonReplay",
                    path, rows, "experimental" if experimental else "standard"], check=True)


jar = "target/burrtoken-2.0.0-SNAPSHOT.jar"
src = Path(__file__).parent
with tempfile.TemporaryDirectory() as directory:
    tmp = Path(directory)
    subprocess.run(["javac", "-cp", jar, "-d", tmp, src / "JsonReplay.java"], check=True)
    subprocess.run([sys.executable, "-B", src / "json-fixtures.py", tmp], check=True)
    for name in ("bert", "unigram", "byte"):
        replay(tmp / (name + ".json"), ["a", "b", "hello", "s", "world", "ly", "🌊", "中", "café",
               " ", "  ", "\n", "!", "HELLO"], 500, name != "byte")
    for name in ("qwen", "tekken", "gemma", "NFD", "NFKC", "NFKD"):
        replay(tmp / (name + ".json"), ["a", "b", "abc", "aB", "Ba", "AB", "12", "hello", "é", "é",
               "🌊", "中", "\n", " ", "  ", "!", "<|im_end|>", "<bos>", "</s>", "ﬁ", "Ｋ", "²"],
               500, name in ("tekken", "gemma"))
    if len(sys.argv) == 2:
        replay(Path(sys.argv[1]), ["🌊", "a", " the", "été", "世界", "\n", "\r\n", "\t", "<|eot_id|>",
               "<|begin_of_text|>", "<|end_of_text|>", "𐐀", "1234", "'re", "🦊", "  ", "é", "!"], 1000, False)
