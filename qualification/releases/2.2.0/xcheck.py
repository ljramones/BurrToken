#!/usr/bin/env python3
"""BG6 supplementary cross-check: Transformers 5.27.1 against the primary oracle's recorded model inputs.

    HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1 TOKENIZERS_PARALLELISM=false RAYON_NUM_THREADS=1 \
      venv/bin/python -I -B xcheck.py MINILM_DIR OUT_JSON (CASES BATCHES ORACLE_DIR SET...)...

For every TRUNCATE line the primary oracle (tokenizers 0.23.3, oracle O-MI) recorded with status ok, Transformers is
called with matched settings and must give the same input_ids, attention_mask, token_type_ids, length and truncation
flag. Two loading routes are checked: PreTrainedTokenizerFast on the unchanged tokenizer.json, and AutoTokenizer on
the publisher's snapshot directory (local files only, no remote code). Modes: P = split_special_tokens False,
L = True. Unsupported here, and counted separately: REFUSE (Transformers has no refusal policy; its expectation
derives from the TRUNCATE call plus the raw length) and shapes below the frame. Batches are called as one batch call.
Known divergence: Transformers treats text_pair="" as no pair; such differences are counted separately.
"""
import base64, json, sys
from collections import Counter, defaultdict
import transformers
from transformers import AutoTokenizer, PreTrainedTokenizerFast

minilm, out = sys.argv[1], sys.argv[2]
groups, rest = [], sys.argv[3:]
while rest:
    cases, batches, oracle = rest[:3]
    rest = rest[3:]
    sets = []
    while rest and not rest[0].endswith(".tsv") and "/" not in rest[0]:
        sets.append(rest.pop(0))
    groups.append((cases, batches, oracle, sets))

routes = {
    "fast-file": PreTrainedTokenizerFast(tokenizer_file=f"{minilm}/tokenizer.json", unk_token="[UNK]", sep_token="[SEP]",
                                         pad_token="[PAD]", cls_token="[CLS]", mask_token="[MASK]"),
    "auto-dir": AutoTokenizer.from_pretrained(minilm, local_files_only=True, trust_remote_code=False),
}
unb64 = lambda s: None if s == "-" else base64.b64decode(s).decode("utf-8")
ints = lambda s: [int(x) for x in s.split(",")] if s else []


def call(tok, a, b, L, mode):
    kw = dict(add_special_tokens=True, padding="max_length", truncation="longest_first", max_length=L,
              return_token_type_ids=True, return_attention_mask=True, split_special_tokens=(mode == "L"))
    enc = tok(a, b, **kw) if b is not None else tok(a, **kw)
    raw = dict(add_special_tokens=False, split_special_tokens=(mode == "L"))
    if isinstance(a, list):
        rawa = [len(x) for x in tok(a, **raw)["input_ids"]]
        rawb = [len(x) for x in tok(b, **raw)["input_ids"]] if b is not None else [0] * len(a)
        return [(enc["input_ids"][i], enc["attention_mask"][i], enc["token_type_ids"][i], rawa[i] + rawb[i]) for i in range(len(a))]
    n = len(tok(a, **raw)["input_ids"]) + (len(tok(b, **raw)["input_ids"]) if b is not None else 0)
    return [(enc["input_ids"], enc["attention_mask"], enc["token_type_ids"], n)]


def agree(got, ref):
    ids, mask, types, raw = got
    length = sum(mask)
    content = length - (3 if ref["pair"] else 2)
    truncated = int(raw > content)
    return ids == ref["ids"] and mask == ref["mask"] and types == ref["types"] and length == ref["length"] \
        and truncated == ref["truncated"]


report = {"transformers": transformers.__version__, "routes": {}, "sets": {}}
for route, tok in routes.items():
    report["routes"][route] = {"class": type(tok).__name__, "backend_tokenizers": __import__("tokenizers").__version__}
for cases_path, batches_path, oracle, sets in groups:
    cases = {}
    for line in open(cases_path, encoding="utf-8"):
        s, cid, kind, L, a, b = line.rstrip("\n").split("\t")
        cases[(s, cid)] = (unb64(a), unb64(b) if kind == "pair" else None)
    batches = defaultdict(list)
    for line in open(batches_path, encoding="utf-8"):
        s, name, kind, L, row, a, b = line.rstrip("\n").split("\t")
        if row != "-1":
            batches[(s, name)].append((unb64(a), unb64(b) if kind == "pair" else None))
    for s in sets:
        refs = defaultdict(dict)
        unsupported = Counter()
        for line in open(f"{oracle}/{s}.tsv", encoding="utf-8"):
            f = line.rstrip("\n").split("\t")
            if s.startswith(("batches", "fresh-batches")):
                _, name, mode, policy, row, status = f[:6]
                if policy != "T" or status != "ok":
                    unsupported["refuse-status" if policy == "R" else status] += 1
                    continue
                width, length, trunc, ids, mask, types = f[6:12]
                pair = batches[(s, name)][0][1] is not None
                refs[("batch", name, mode, int(width))][int(row)] = dict(ids=ints(ids), mask=ints(mask), types=ints(types),
                                                                       length=int(length), truncated=int(trunc), pair=pair)
            else:
                _, cid, mode, policy, status = f[:5]
                if policy != "T" or status != "ok":
                    unsupported["refuse" if policy == "R" else status.split(":")[-1]] += 1
                    continue
                width, length, trunc, ids, mask, types = f[5:11]
                pair = cases[(s, cid)][1] is not None
                refs[("case", cid, mode, int(width))][0] = dict(ids=ints(ids), mask=ints(mask), types=ints(types),
                                                              length=int(length), truncated=int(trunc), pair=pair)
        result = {"unsupported": dict(unsupported)}
        for route, tok in routes.items():
            matched = differ = errors = empty_second = 0
            examples = []
            for (shape, key, mode, L), rows in refs.items():
                try:
                    if shape == "batch":
                        items = batches[(s, key)]
                        a = [x[0] for x in items]
                        b = [x[1] for x in items] if items[0][1] is not None else None
                        got = call(tok, a, b, L, mode)
                    else:
                        a, b = cases[(s, key)]
                        got = call(tok, a, b, L, mode)
                except Exception as e:
                    errors += len(rows)
                    if len(examples) < 5:
                        examples.append(f"{key} {mode} L={L}: {type(e).__name__}: {str(e)[:120]}")
                    continue
                for r, ref in rows.items():
                    if agree(got[r], ref):
                        matched += 1
                    else:
                        differ += 1
                        second = (batches[(s, key)][r][1] if shape == "batch" else cases[(s, key)][1])
                        empty_second += second == ""
                        if len(examples) < 5:
                            examples.append(f"{key} {mode} L={L} row {r}" + (" (empty second text)" if second == "" else ""))
            result[route] = {"lines": matched + differ + errors, "matched": matched, "differ": differ, "errors": errors,
                             "differ_empty_second_text": empty_second, "examples": examples}
        report["sets"][s] = result
        print(s, {r: (result[r]["matched"], result[r]["lines"]) for r in routes}, "unsupported", dict(unsupported), flush=True)
json.dump(report, open(out, "w"), indent=1, sort_keys=True)
total = {r: sum(v[r]["matched"] for v in report["sets"].values()) for r in routes}
lines = {r: sum(v[r]["lines"] for v in report["sets"].values()) for r in routes}
print("total", {r: f"{total[r]}/{lines[r]}" for r in routes})
other = {r: sum(v[r]["differ"] - v[r]["differ_empty_second_text"] + v[r]["errors"] for v in report["sets"].values()) for r in routes}
empty = {r: sum(v[r]["differ_empty_second_text"] for v in report["sets"].values()) for r in routes}
print("differences with an empty second text", empty, "other differences or errors", other)
# Exit 0 when every difference is the documented empty-second-text divergence (Transformers drops text_pair="").
sys.exit(0 if all(other[r] == 0 for r in routes) else 1)
