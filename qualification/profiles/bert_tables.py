#!/usr/bin/env python3
"""Write BertTables.java: the Unicode data that Hugging Face tokenizers' BertNormalizer and BertPreTokenizer use.

Usage: python3 bert_tables.py unicode_categories-0.1.1.crate unicode-normalization-alignments-0.1.12.crate \
    src/main/java/org/dynamisengine/burrtoken/BertTables.java

Needs Python with unicodedata 17.0.0 (CPython 3.15). The two crate archives are the ones tokenizers links. Each is
checked against its crates.io checksum, and the tables are read from it directly, without unpacking or building.

  unicode_categories 0.1.1      Cc, Cf, Co, Mn and P*: tokenizers' clean_text controls, its strip_accents
                                nonspacing marks and BertPreTokenizer's punctuation. The crate generated its tables
                                from a UnicodeData.txt, and their contents are those of Unicode 8.0.0.
  unicode-normalization-        Full canonical decompositions and canonical combining classes, Unicode 9.0.0
  alignments 0.1.12             (the crate's UNICODE_VERSION). Hangul syllables decompose by the standard algorithm.
  Unicode 17.0.0                Lowercase mappings, as Rust's char::to_lowercase in the tokenizers 0.23.3 build.
  White_Space, is_chinese_char  Rust's char::is_whitespace (the White_Space property, unchanged since Unicode 6.3.0)
                                and tokenizers' fixed ideograph ranges.

Each table is checked against its source before it is written. The definition identity covers every table.
"""
import gzip, hashlib, io, re, sys, tarfile, unicodedata

CRATES = {
    "unicode_categories-0.1.1": "39ec24b3121d976906ece63c9daad25b85969647682eee313cb5779fdd69e14e",
    "unicode-normalization-alignments-0.1.12": "43f613e4fa046e69818dd287fdc4bc78175ff20331479dab6e1b0f98d57062de",
}
OTHER, DELETE, SPACE, IDEOGRAPH, PUNCTUATION, NONSPACING = range(6)
WHITE_SPACE = [(0x09, 0x0D), (0x20, 0x20), (0x85, 0x85), (0xA0, 0xA0), (0x1680, 0x1680), (0x2000, 0x200A),
               (0x2028, 0x2029), (0x202F, 0x202F), (0x205F, 0x205F), (0x3000, 0x3000)]
IDEOGRAPHS = [(0x4E00, 0x9FFF), (0x3400, 0x4DBF), (0x20000, 0x2A6DF), (0x2A700, 0x2B73F), (0x2B740, 0x2B81F),
              (0x2B920, 0x2CEAF), (0xF900, 0xFAFF), (0x2F800, 0x2FA1F)]
PRIVATE_USE = [(0xE000, 0xF8FF), (0xF0000, 0xFFFFD), (0x100000, 0x10FFFD)]
SCALARS = [c for c in range(0x110000) if not 0xD800 <= c <= 0xDFFF]
HANGUL = (0xAC00, 0xAC00 + 11172 - 1)


def read_crate(path, name):
    data = open(path, "rb").read()
    digest = hashlib.sha256(data).hexdigest()
    if digest != CRATES[name]:
        sys.exit(f"{path}: sha256 {digest}, expected {CRATES[name]} for {name}")
    files = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        for member in tar.getmembers():
            if member.isfile() and member.name.endswith(".rs"):
                files[member.name] = tar.extractfile(member).read().decode("utf-8")
    return files, digest


def char_table(source, name):
    m = re.search(r"pub static " + name + r" : &'static \[char\] = &\[(.*?)\];", source, re.S)
    values = [int(x, 16) for x in re.findall(r"'\\u\{([0-9A-Fa-f]+)\}'", m.group(1))]
    assert values == sorted(values) and len(values) == len(set(values)), name
    return set(values)


def load(categories_crate, normalization_crate):
    cat, cat_digest = read_crate(categories_crate, "unicode_categories-0.1.1")
    norm, norm_digest = read_crate(normalization_crate, "unicode-normalization-alignments-0.1.12")
    tables = cat["unicode_categories-0.1.1/src/tables.rs"]
    lib = cat["unicode_categories-0.1.1/src/lib.rs"]
    # tokenizers: is_control = c.is_other() = Cc | Cf | Co; Cn and Cs have no table.
    assert "self.is_other_control()\n            || self.is_other_format()\n            || self.is_other_private_use()\n    }" in lib
    for a, b in PRIVATE_USE:
        assert "'\\u{%X}'...'\\u{%X}' => true" % (a, b) in lib
    control = char_table(tables, "OTHER_CONTROL") | char_table(tables, "OTHER_FORMAT")
    control |= {c for a, b in PRIVATE_USE for c in range(a, b + 1)} | char_table(tables, "OTHER_PRIVATE_USE")
    nonspacing = char_table(tables, "MARK_NONSPACING")
    punctuation = set()
    for name in ("CONNECTOR", "DASH", "CLOSE", "FINAL_QUOTE", "INITIAL_QUOTE", "OTHER", "OPEN"):
        punctuation |= char_table(tables, "PUNCTUATION_" + name)
    punctuation |= {c for c in range(0x21, 0x7F) if chr(c) in "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"}

    ntables = norm["unicode-normalization-alignments-0.1.12/src/tables.rs"]
    assert "pub const UNICODE_VERSION: (u64, u64, u64) = (9, 0, 0);" in ntables
    m = re.search(r"CANONICAL_COMBINING_CLASS_KV: &\[u32\] = &\[(.*?)\];", ntables, re.S)
    ccc = {}
    for kv in re.findall(r"0x([0-9A-Fa-f]+)", m.group(1)):
        kv = int(kv, 16)
        ccc[kv >> 8] = kv & 0xFF
    assert all(v for v in ccc.values())
    m = re.search(r"CANONICAL_DECOMPOSED_KV: &\[\(u32, &'static \[char\]\)\] = &\[(.*?)\n\];", ntables, re.S)
    decomposition = {}
    for key, chars in re.findall(r"\(0x([0-9A-Fa-f]+), &\[([^\]]*)\]\)", m.group(1)):
        decomposition[int(key, 16)] = [int(x, 16) for x in re.findall(r"\\u\{([0-9A-Fa-f]+)\}", chars)]
    assert len(decomposition) == len(re.findall(r"\(0x", m.group(1)))
    assert not any(HANGUL[0] <= c <= HANGUL[1] for c in decomposition)

    assert unicodedata.unidata_version == "17.0.0", "needs unicodedata 17.0.0 (CPython 3.15)"
    lower = {}
    for c in SCALARS:
        mapped = chr(c).lower()
        if mapped != chr(c):
            lower[c] = [ord(x) for x in mapped]

    space = {c for a, b in WHITE_SPACE for c in range(a, b + 1)}
    ideograph = {c for a, b in IDEOGRAPHS for c in range(a, b + 1)}
    klass = {}
    for c in SCALARS:
        if c == 0 or c == 0xFFFD or (c in control and c not in (9, 10, 13)):
            klass[c] = DELETE
        elif c in space:
            klass[c] = SPACE
        elif c in ideograph:
            klass[c] = IDEOGRAPH
        elif c in punctuation:
            klass[c] = PUNCTUATION
        elif c in nonspacing:
            klass[c] = NONSPACING
        else:
            klass[c] = OTHER
    # The classes are disjoint apart from the controls that BertNormalizer deletes before it maps whitespace.
    assert not (punctuation & nonspacing) and not (ideograph & (punctuation | nonspacing | control | space))
    assert not (space & (punctuation | nonspacing)) and (space & control) == {9, 10, 11, 12, 13, 0x85}
    return dict(klass=klass, ccc=ccc, decomposition=decomposition, lower=lower,
                sources={"unicode_categories-0.1.1": cat_digest, "unicode-normalization-alignments-0.1.12": norm_digest,
                         "unicodedata": unicodedata.unidata_version, "python": sys.version.split()[0]})


# The pipeline, for the generator's own checks and for qualification tools.
def clean(text, t):
    out = []
    for ch in text:
        k = t["klass"].get(ord(ch), OTHER)
        if k == DELETE:
            continue
        out.append(" " if k == SPACE else ch)
    return "".join(out)


def ideographs(text, t):
    return "".join(f" {ch} " if t["klass"].get(ord(ch)) == IDEOGRAPH else ch for ch in text)


def nfd(text, t):
    out = []
    for ch in text:
        c = ord(ch)
        if HANGUL[0] <= c <= HANGUL[1]:
            s = c - 0xAC00
            out += [0x1100 + s // 588, 0x1161 + (s % 588) // 28] + ([0x11A7 + s % 28] if s % 28 else [])
        else:
            out += t["decomposition"].get(c, [c])
    # Canonical ordering: a stable sort by combining class of each run of non-starters.
    i = 0
    while i < len(out):
        if t["ccc"].get(out[i], 0) == 0:
            i += 1
            continue
        j = i
        while j < len(out) and t["ccc"].get(out[j], 0):
            j += 1
        out[i:j] = sorted(out[i:j], key=lambda c: t["ccc"][c])
        i = j
    return "".join(map(chr, out))


def strip(text, t):
    return "".join(ch for ch in text if t["klass"].get(ord(ch)) != NONSPACING)


def lowercase(text, t):
    return "".join("".join(map(chr, t["lower"][ord(ch)])) if ord(ch) in t["lower"] else ch for ch in text)


def normalize(text, t):
    return lowercase(strip(nfd(ideographs(clean(text, t), t), t), t), t)


def pretokenize(normalized, t):
    words, word = [], []
    for ch in normalized:
        k = t["klass"].get(ord(ch), OTHER)
        if k == SPACE:
            if word: words.append("".join(word)); word = []
        elif k == PUNCTUATION:
            if word: words.append("".join(word)); word = []
            words.append(ch)
        else:
            word.append(ch)
    if word: words.append("".join(word))
    return words


# Java source.
SAFE = {0x0a: '\\n', 0x0d: '\\r', 0x22: '\\"', 0x5c: '\\\\'}


def java_string(units, indent="            "):
    pieces = [SAFE.get(u, '\\u%04x' % u) for u in units]
    lines, line = [], ''
    for piece in pieces:
        line += piece
        if len(line) >= 114:
            lines.append(line); line = ''
    if line: lines.append(line)
    assert sum(1 if u < 0x80 and u else 2 if u < 0x800 else 3 for u in units) < 65535
    return '"' + ('"\n' + indent + '+ "').join(lines) + '"'


def utf16(c):
    return [c] if c < 0x10000 else [0xD800 + ((c - 0x10000) >> 10), 0xDC00 + ((c - 0x10000) & 0x3FF)]


def runs(values):
    """(start, value) for each change of value over all code points, surrogates included as the preceding value."""
    out, previous = [], None
    for c in range(0x110000):
        v = values(c)
        if v != previous:
            out.append((c, v)); previous = v
    return out


def emit(t, path):
    klass = runs(lambda c: t["klass"].get(c, OTHER) if not 0xD800 <= c <= 0xDFFF else OTHER)
    ccc = runs(lambda c: t["ccc"].get(c, 0))
    class_units = [u for s, k in klass for u in ((k << 5) | (s >> 16), s & 0xFFFF)]
    ccc_units = [u for s, v in ccc for u in ((v << 5) | (s >> 16), s & 0xFFFF)]
    decomposition_units = []
    for c in sorted(t["decomposition"]):
        body = [u for d in t["decomposition"][c] for u in utf16(d)]
        assert len(body) < 32
        decomposition_units += [(len(body) << 5) | (c >> 16), c & 0xFFFF] + body
    # Lowercase: runs of (first, last, stride, delta), and the multi-scalar mappings apart.
    single = {c: m[0] for c, m in t["lower"].items() if len(m) == 1}
    multiple = {c: m for c, m in t["lower"].items() if len(m) > 1}
    lower_runs, keys, i = [], sorted(single), 0
    while i < len(keys):
        first, delta = keys[i], single[keys[i]] - keys[i]
        stride, last, j = 1, first, i + 1
        if j < len(keys) and keys[j] - first in (1, 2) and single[keys[j]] - keys[j] == delta:
            stride = keys[j] - first
            while j < len(keys) and keys[j] - last == stride and single[keys[j]] - keys[j] == delta:
                last = keys[j]; j += 1
        lower_runs.append((first, last, stride, delta)); i = j if last != first else i + 1
    lower_units = []
    for first, last, stride, delta in lower_runs:
        target = first + delta
        assert last - first < 0x10000
        lower_units += [(stride << 5) | (first >> 16), first & 0xFFFF, last - first, target >> 16, target & 0xFFFF]
    multiple_units = []
    for c in sorted(multiple):
        body = [u for d in multiple[c] for u in utf16(d)]
        multiple_units += [(len(body) << 5) | (c >> 16), c & 0xFFFF] + body
    # Check the decoded runs against the source mapping for every scalar.
    decoded = {}
    for first, last, stride, delta in lower_runs:
        for c in range(first, last + 1, stride):
            decoded[c] = c + delta
    assert decoded == single, "lowercase runs"
    src = f'''package org.dynamisengine.burrtoken;

/**
 * Generated by qualification/profiles/bert_tables.py. Do not edit. The Unicode data of Hugging Face tokenizers'
 * BertNormalizer and BertPreTokenizer: controls, nonspacing marks and punctuation from unicode_categories 0.1.1
 * (sha256 {t["sources"]["unicode_categories-0.1.1"][:16]}…, Unicode 8.0.0 contents), canonical decompositions and
 * combining classes from unicode-normalization-alignments 0.1.12 (sha256
 * {t["sources"]["unicode-normalization-alignments-0.1.12"][:16]}…, Unicode 9.0.0), lowercase mappings from Unicode
 * {t["sources"]["unicodedata"]}, White_Space and tokenizers' ideograph ranges.
 */
final class BertTables {{
    private BertTables() {{}}
    static final int OTHER = 0, DELETE = 1, SPACE = 2, IDEOGRAPH = 3, PUNCTUATION = 4, NONSPACING = 5;
    /** Pairs: class in the top bits with the start's plane, then the start's low 16 bits. {len(klass)} runs. */
    static final String CLASSES =
            {java_string(class_units)};
    /** Pairs: canonical combining class in the top bits with the start's plane, then the low bits. {len(ccc)} runs. */
    static final String COMBINING =
            {java_string(ccc_units)};
    /** UTF-16 length in the top bits with the plane, the low bits, then the full decomposition. {len(t["decomposition"])} entries. */
    static final String DECOMPOSITIONS =
            {java_string(decomposition_units)};
    /** Fives: stride in the top bits with the first scalar's plane, its low bits, the run's length less one, then the
     * first scalar's lowercase as plane and low bits. Each later scalar of the run maps at the same distance. {len(lower_runs)} runs. */
    static final String LOWER =
            {java_string(lower_units)};
    /** As DECOMPOSITIONS, for the lowercase mappings longer than one scalar. {len(multiple)} entries. */
    static final String LOWER_EXPANDING =
            {java_string(multiple_units)};
}}
'''
    open(path, "w", encoding="utf-8").write(src)
    return dict(classes=len(klass), combining=len(ccc), decompositions=len(t["decomposition"]),
                lower_runs=len(lower_runs), lower_expanding=len(multiple), bytes=len(src.encode()),
                sha256=hashlib.sha256(src.encode()).hexdigest())


if __name__ == "__main__":
    tables = load(sys.argv[1], sys.argv[2])
    print(emit(tables, sys.argv[3]), tables["sources"])
