#!/usr/bin/env python3
"""BG6 fresh, previously unseen model-input cases (seed 2026122906), frozen before any candidate run.

    python3 -I -B fresh_cases.py MINILM_TOKENIZER_JSON PRIOR_TEXT_FILES... -- OUTDIR

Writes OUTDIR/cases.tsv and OUTDIR/batches.tsv in the BG3-BG5 formats (texts base64 UTF-8) and OUTDIR/FREEZE6.json.
Texts are built from MiniLM vocabulary pieces, mixed scripts, accents, controls, literal specials and punctuation.
Any text found in the prior inputs (BG2 and BG3-BG5 inputs, EX-2 frozen texts) is discarded, so none was seen
before. Sets: fresh-singles, fresh-pairs (each pair also swapped), fresh-batches.
"""
import base64, hashlib, json, os, random, sys, time

SEED = 2026122906
args = sys.argv[1:]
cut = args.index("--")
tok_json, priors, out = args[0], args[1:cut], args[cut + 1]

vocab = json.load(open(tok_json, encoding="utf-8"))["model"]["vocab"]
words = sorted(w for w in vocab if w.isalpha() and not w.startswith("##") and not w.startswith("[") and len(w) > 1)
pieces = sorted(w[2:] for w in vocab if w.startswith("##") and w[2:].isalpha())

prior = set()
for path in priors:
    for line in open(path, encoding="utf-8", errors="surrogateescape"):
        for field in line.rstrip("\n").split("\t"):
            if len(field) >= 4 and len(field) % 4 == 0:
                try:
                    prior.add(base64.b64decode(field, validate=True).decode("utf-8"))
                    continue
                except Exception:
                    pass
            prior.add(field)

rng = random.Random(SEED)
SCRIPTS = ["\u4e00\u4e8c\u4e09\u5927\u5b66\u751f", "\u0391\u03b2\u03b3\u03c3\u03c2\u03a3", "\u0430\u0431\u0432\u0413\u0414",
           "\u05d0\u05d1\u05d2", "\u0627\u0644\u0639\u0631\u0628", "\u0915\u093f\u0924\u093e\u092c", "\uac00\ub098\ub2e4\ud55c",
           "\u3042\u3044\u30a2\u30a4", "\u0e01\u0e02\u0e04", "\u00e9\u00e8\u00ea\u00eb\u00c5\u00df\u0130\u0131",
           "\U0001f600\U0001f680\u2764\ufe0f\U0001f44d\U0001f3fd", "\ufb01\ufb02\u2160\u00bd\u2122"]
CONTROLS = ["\u0000", "\ufffd", "\u00ad", "\u200b", "\ufeff", "\u000b", "\u000c", "\u0085", "\u2028", "\u0301", "\u0308"]
SPECIALS = ["[CLS]", "[SEP]", "[PAD]", "[MASK]", "[UNK]", "[cls]", "[ SEP ]", "[PAD][PAD]"]
PUNCT = list(",.;:!?'\"()[]{}<>/\\|@#$%^&*-_+=~`") + ["...", "--", "\u2014", "\u00ab", "\u00bb", "\u201c", "\u201d"]


def token():
    r = rng.random()
    if r < 0.55:
        w = rng.choice(words)
        if rng.random() < 0.15:
            w = w.capitalize() if rng.random() < 0.7 else w.upper()
        if rng.random() < 0.2:
            w += rng.choice(pieces)
        return w
    if r < 0.70:
        s = rng.choice(SCRIPTS)
        return "".join(rng.choice(s) for _ in range(rng.randint(1, 4)))
    if r < 0.82:
        return rng.choice(PUNCT)
    if r < 0.88:
        return str(rng.randint(0, 10 ** rng.randint(1, 7)))
    if r < 0.94:
        return rng.choice(SPECIALS)
    return rng.choice(words) + rng.choice(CONTROLS) + rng.choice(words)


def text(n):
    out = []
    for _ in range(n):
        out.append(token())
        out.append(rng.choice([" ", " ", " ", " ", "", "  ", "\t", "\n"]))
    return "".join(out).strip(" ") if rng.random() < 0.8 else "".join(out)


def fresh(n):
    n = max(n, 1)  # an empty text is never unseen
    for _ in range(10000):
        t = text(n)
        if t not in prior:
            prior.add(t)
            return t
    raise SystemExit("no unseen text found")


def b64(t):
    return base64.b64encode(t.encode("utf-8")).decode("ascii")


def length_for(n_pieces_guess):
    return rng.choice([2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 16, 24, 32, 48, 64, 96, 128, 256, 512]) if rng.random() < 0.7 \
        else max(3, n_pieces_guess + rng.randint(-6, 6))


cases, batches = [], []
for i in range(400):
    n = rng.choice([0, 1, 2, 3, 5, 8, 13, 21, 40, 80, 160]) if i % 10 else rng.randint(150, 400)
    t = fresh(n) if n else fresh(1)
    L = length_for(n * 2)
    cases.append(("fresh-singles", "s%03d" % i, "single", max(2, L), b64(t), "-"))
for i in range(400):
    a, b = fresh(rng.choice([1, 2, 3, 5, 8, 13, 30, 60])), fresh(rng.choice([1, 2, 3, 5, 8, 13, 30, 60]))
    if i % 25 == 0:
        b = a  # a tie of identical sequences
    L = max(3, length_for(10))
    cases.append(("fresh-pairs", "p%03d" % i, "pair", L, b64(a), b64(b)))
    cases.append(("fresh-pairs", "p%03d-swap" % i, "pair", L, b64(b), b64(a)))
for i in range(24):
    kind = "single" if i % 2 == 0 else "pair"
    L = rng.choice([8, 16, 32, 128])
    size = [1, 2, 7, 16, 33, 40][i % 6]
    name = "%s-%02d@%d" % (kind + "s", i, L)
    rows = []
    for r in range(size):
        a = fresh(rng.choice([0, 1, 3, 9, 25, 70])) if rng.random() > 0.08 else fresh(1)
        b = fresh(rng.choice([1, 3, 9, 25, 70])) if kind == "pair" else None
        if r and rng.random() < 0.15:
            a, b = rows[0][0], rows[0][1]  # duplicate row
        rows.append((a, b))
    for r, (a, b) in enumerate(rows):
        batches.append(("fresh-batches", name, kind, L, r, b64(a), b64(b) if b is not None else "-"))

os.makedirs(out, exist_ok=False)
with open(os.path.join(out, "cases.tsv"), "w", encoding="utf-8") as f:
    for c in cases:
        f.write("\t".join(map(str, c)) + "\n")
with open(os.path.join(out, "batches.tsv"), "w", encoding="utf-8") as f:
    for b in batches:
        f.write("\t".join(map(str, b)) + "\n")
digest = lambda p: hashlib.sha256(open(p, "rb").read()).hexdigest()
freeze = {"frozen_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()), "seed": SEED,
          "generator_sha256": digest(os.path.abspath(__file__)), "minilm_tokenizer_json_sha256": digest(tok_json),
          "prior_files": len(priors), "prior_texts": len(prior),
          "cases_tsv_sha256": digest(os.path.join(out, "cases.tsv")),
          "batches_tsv_sha256": digest(os.path.join(out, "batches.tsv")),
          "counts": {"fresh-singles": 400, "fresh-pairs": 800, "fresh-batches": 24,
                     "fresh-batch-rows": len(batches)}}
json.dump(freeze, open(os.path.join(out, "FREEZE6.json"), "w"), indent=1)
print(json.dumps(freeze, indent=1))
