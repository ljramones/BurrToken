"""Write utf8-cases.tsv, the byte-input cases of the conformance suite, from 1.1.0.

Each row is: name, backing bytes as hex, offset, length, BOS, parseSpecial, expected outcome. The outcome is
`text` (the slice is valid UTF-8, and its IDs must equal those of the same text as a String), `range` (the slice
lies outside the array) or `MALFORMED_INPUT UTF8_INDEX <n>`. Python's strict UTF-8 decoder sets the verdicts and
positions, independently of the JDK.
"""
import sys

INT_MAX = 2**31 - 1


def outcome(backing, offset, length):
    if offset < 0 or length < 0 or offset + length > len(backing):
        return "range"
    try:
        backing[offset:offset + length].decode("utf-8", errors="strict")
        return "text"
    except UnicodeDecodeError as error:
        return f"MALFORMED_INPUT UTF8_INDEX {error.start}"


def rows():
    cut = bytes.fromhex("aabbc3a9f09f9880e282ac")
    yield "slice-cut-inside-euro", cut, 2, 8, 0, 1
    yield "slice-whole-e-acute-emoji-euro", cut, 2, 9, 0, 1
    yield "slice-whole-with-bos", cut, 2, 9, 1, 1
    hello = b"hello"
    yield "empty", hello, 0, 0, 0, 1
    yield "empty-with-bos", hello, 2, 0, 1, 1
    yield "offset-at-end", hello, 5, 0, 0, 1
    yield "range-negative-offset", hello, -1, 2, 0, 1
    yield "range-negative-length", hello, 0, -1, 0, 1
    yield "range-past-end", hello, 3, 3, 0, 1
    yield "range-offset-past-end", hello, 6, 0, 0, 1
    yield "range-overflow", hello, 2, INT_MAX, 0, 1
    yield "embedded-nul", b"a\x00b \x00", 0, 5, 0, 1
    controls = "ab<|eot_id|>cd<|eot_id|>".encode()
    for start in range(len(controls) + 1):
        for end in range(start, len(controls) + 1):
            for parse in (0, 1):
                yield f"control-slice-{start}-{end}", controls, start, end - start, 0, parse
    broken = {"lone-continuation": "80", "overlong-c0": "c0af", "overlong-c1": "c1bf", "overlong-e0": "e09fbf",
              "overlong-f0": "f08fbfbf", "surrogate-high": "eda080", "surrogate-low": "edbfbf", "above-max": "f4908080",
              "lead-f5": "f5808080", "byte-ff": "ff", "cut-two": "c3", "cut-three": "e282", "cut-four": "f09f98",
              "bad-second": "e241", "bad-third": "e28241", "bad-fourth": "f09f9841"}
    valid = {"max-scalar": "f48fbfbf", "nonchar-fffe": "efbfbe", "bom": "efbbbf", "last-before-surrogates": "ed9fbf",
             "first-after-surrogates": "ee8080", "first-four-byte": "f0908080", "nul": "00", "del": "7f"}
    for run in (0, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 95, 96, 97):
        ascii_run = b"x y " * (run // 4) + b"xyz"[: run % 4]
        for name, piece in {**broken, **valid, "e-acute": "c3a9", "emoji": "f09f9880"}.items():
            backing = b"\xff" + ascii_run + bytes.fromhex(piece) + b" tail"
            yield f"after-{run}-ascii-{name}", backing, 1, len(backing) - 1, 0, 1
            yield f"tail-{run}-ascii-{name}", backing, 1, len(ascii_run) + len(bytes.fromhex(piece)), 0, 1


def main(out):
    lines = []
    for name, backing, offset, length, bos, parse in rows():
        lines.append("\t".join((name, backing.hex(), str(offset), str(length), str(bos), str(parse),
                                outcome(backing, offset, length))))
    with open(out, "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main(sys.argv[1])
