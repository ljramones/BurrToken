"""Write the SmolLM2 vocabulary and NNJava's frozen exchange as line files for NnjavaFrozenReplay. Usage: TOKENIZER_JSON EXCHANGE_JSONL OUT_DIR."""
import base64, json, sys
tok, exchange, out = sys.argv[1:4]
d = json.load(open(tok, encoding="utf-8"))
vocab = d["model"]["vocab"]
added = {t["id"]: t for t in d.get("added_tokens", [])}
n = max(max(vocab.values()), max(added, default=-1)) + 1
pieces = [None] * n
for piece, i in vocab.items(): pieces[i] = piece
for i, t in added.items(): pieces[i] = t["content"]
assert all(p is not None for p in pieces)
b64 = lambda s: base64.b64encode(s.encode("utf-8")).decode()
with open(out + "/vocab.txt", "w") as f:
    for i, p in enumerate(pieces):
        f.write(f"{3 if i in added and added[i].get('special') else 1}\t{b64(p)}\n")
with open(out + "/merges.txt", "w") as f:
    for m in d["model"]["merges"]:
        f.write(b64(m if isinstance(m, str) else " ".join(m)) + "\n")
with open(out + "/frozen.txt", "w") as f:
    for line in open(exchange, encoding="utf-8"):
        r = json.loads(line)
        units = r["text"].encode("utf-16-le", "surrogatepass")
        hexu = units.hex()
        ids = lambda a: "-" if a is None else ",".join(map(str, a))
        f.write(f"{r['index']}\t{hexu}\t{ids(r['plain'])}\t{ids(r['special'])}\n")
print("vocabulary", n, "controls", sum(1 for t in added.values() if t.get("special")), "merges", len(d["model"]["merges"]))
