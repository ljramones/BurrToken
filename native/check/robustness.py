"""Damaged GGUF files and bad arguments must be refused with a status, never crash the process.

    python3 -I -B native/check/robustness.py LIBRARY MODEL.gguf SCRATCH_FOLDER

It writes truncated and corrupted copies of the model's header (never its weights) to SCRATCH_FOLDER, opens each
through libburrtoken and checks the status. It also sends bad handles, flags, lengths and UTF-8.
"""

import ctypes
import os
import random
import struct
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))),
                                "examples", "python"))
from burrtoken import BurrError, Library  # noqa: E402


def header_size(path):
    """Bytes up to the end of the key-value section, by walking it."""
    with open(path, "rb") as f:
        data = f.read(64 << 20)
    widths = {0: 1, 1: 1, 2: 2, 3: 2, 4: 4, 5: 4, 6: 4, 7: 1, 10: 8, 11: 8, 12: 8}

    def skip(at, kind):
        if kind == 8:
            return at + 8 + struct.unpack_from("<Q", data, at)[0]
        if kind == 9:
            element, count = struct.unpack_from("<IQ", data, at)
            at += 12
            if element in widths:
                return at + count * widths[element]
            for _ in range(count):
                at = skip(at, element)
            return at
        return at + widths[kind]

    keys = struct.unpack_from("<Q", data, 16)[0]
    at = 24
    for _ in range(keys):
        at = skip(at, 8)
        kind = struct.unpack_from("<I", data, at)[0]
        at = skip(at + 4, kind)
    return at, data[:at]


def main(library_path, model, scratch):
    library = Library(library_path)
    size, header = header_size(model)
    os.makedirs(scratch, exist_ok=True)
    path = os.path.join(scratch, "damaged.gguf")
    rng = random.Random(20261218)
    outcomes = {}

    def attempt(data, label):
        with open(path, "wb") as f:
            f.write(data)
        try:
            library.open_gguf(path).close()
            outcomes["opened"] = outcomes.get("opened", 0) + 1
        except BurrError as e:
            outcomes[e.status] = outcomes.get(e.status, 0) + 1
            if e.status == 99:
                raise SystemExit(f"internal error for {label}: {e}")

    cuts = sorted({0, 1, 4, 8, 23, 24, 25, 100, size - 1} | {rng.randrange(size) for _ in range(150)})
    for cut in cuts:
        attempt(header[:cut], f"truncated at {cut}")
    for trial in range(300):
        data = bytearray(header)
        for _ in range(rng.choice((1, 2, 8))):
            at = rng.randrange(min(size, 4096) if trial % 2 else size)
            data[at] = rng.randrange(256)
        attempt(bytes(data), f"corruption trial {trial}")
    attempt(b"GGUF" + struct.pack("<IQQ", 3, 0, 1) + struct.pack("<Q", 5) + b"tokenizer.ggml.model"[:5] + struct.pack("<I", 9)
            + struct.pack("<IQ", 9, 2**40), "huge nested array")
    os.remove(path)

    # Bad arguments through the Python wrapper and the raw interface.
    tokenizer = library.open_gguf(model)
    lib, thread = library._lib, library.thread()
    count, ids = ctypes.c_int64(), (ctypes.c_int32 * 4)()
    checks = {
        "closed handle": lambda: lib.burr_encode(thread, 987654, b"a", 1, 0, ids, 4, ctypes.byref(count)),
        "unknown flags": lambda: lib.burr_encode(thread, tokenizer.handle, b"a", 1, 64, ids, 4, ctypes.byref(count)),
        "negative length": lambda: lib.burr_encode(thread, tokenizer.handle, b"a", -1, 0, ids, 4, ctypes.byref(count)),
        "null count": lambda: lib.burr_encode(thread, tokenizer.handle, b"a", 1, 0, ids, 4, None),
        "missing file": lambda: lib.burr_open_gguf(thread, os.path.join(scratch, "missing.gguf").encode(), None,
                                                   ctypes.byref(count)),
    }
    for name, call in checks.items():
        status = call()
        print(f"  {name}: status {status}")
        if status in (0, 99):
            raise SystemExit(f"{name} was not refused properly")
    for bad in (b"\xff", b"\xc3", b"\xed\xa0\x80", b"ok\xf4\x90\x80\x80"):
        try:
            tokenizer.encode(bad)
            raise SystemExit(f"malformed UTF-8 {bad!r} accepted")
        except BurrError as e:
            if e.status != 3:
                raise SystemExit(f"malformed UTF-8 {bad!r} gave status {e.status}")
    try:
        tokenizer.decode([10**9])
        raise SystemExit("unknown ID accepted")
    except BurrError as e:
        assert e.status == 8, e
    tokenizer.close()
    try:
        tokenizer.handle = 1
        tokenizer.encode("a")
        raise SystemExit("closed tokenizer accepted")
    except BurrError as e:
        assert e.status == 2, e
    names = {"opened": "opened", 2: "invalid argument", 4: "I/O error (file ends early)", 5: "unsupported",
             6: "invalid definition", 3: "malformed", 9: "limit exceeded", 7: "unrepresentable"}
    summary = ", ".join(f"{names.get(k, k)} {v}" for k, v in sorted(outcomes.items(), key=lambda kv: str(kv[0])))
    print(f"{len(cuts)} truncated and 301 corrupted headers ({size:,} bytes each at most): {summary}; no crash")
    print("Bad handles, flags, lengths, UTF-8 and IDs refused with the documented status codes")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    main(*sys.argv[1:])
