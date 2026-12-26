"""Replay the published Llama 3.1 conformance suite through libburrtoken's C interface.

    python3 -I -B native/check/conformance.py LIBRARY MODEL.gguf burrtoken-<version>-conformance.jar

It runs the checks of qualification/conformance/ConformanceSuite.java: 2,660 encodes against llama.cpp's
digests, 5,320 decodes, the bytes of all 128,256 tokens in both display modes and every end-of-generation flag.
It also requires the qualified definition ID and a remembering encoder that gives the same IDs. Model data
stays where it is; the suite holds only synthetic text and SHA-256 digests.
"""

import hashlib
import os
import struct
import sys
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))),
                                "examples", "python"))
from burrtoken import Library  # noqa: E402

QUALIFIED = "burr.llama31-bpe.v1:18dce9a168352b6fb4fbcd86a0a0355b68b3488f16db6a889e3c70370594d3e3"
END_OF_GENERATION = {128001, 128008, 128009}


def require(ok, context):
    if not ok:
        raise SystemExit(f"Conformance mismatch: {context}")


def main(library_path, model, suite):
    with zipfile.ZipFile(suite) as jar:
        lines = {name: jar.read(f"burr-suite/{name}").decode("ascii").splitlines()
                 for name in ("inputs.tsv", "expected.tsv", "pieces.sha256")}
    cases = {}
    for line in lines["inputs.tsv"]:
        name, text = line.split("\t")[:2]
        cases[name] = bytes.fromhex(text).decode("utf-8", errors="replace")
    require(len(cases) == 665, "case count")
    require(len(lines["expected.tsv"]) == 2660, "expected row count")

    library = Library(library_path)
    tokenizer = library.open_gguf(model, expected_id=QUALIFIED)
    encoder = tokenizer.new_encoder()
    print(library.build_info())
    print(f"definition {tokenizer.definition_id}, encoder path {tokenizer.encoder_path}")

    for row in lines["expected.tsv"]:
        name, bos, special, count, ids_digest, text0, text1 = row.split("\t")
        options = f"{name} BOS={bos} parseSpecial={special}"
        ids = tokenizer.encode(cases[name], add_bos=bos == "1", parse_special=special == "1")
        require(len(ids) == int(count), f"count for {options}")
        require(hashlib.sha256(struct.pack(f"<{len(ids)}i", *ids)).hexdigest() == ids_digest, f"ordered IDs for {options}")
        require(encoder.encode(cases[name], add_bos=bos == "1", parse_special=special == "1") == ids,
                f"remembering encoder for {options}")
        for mode, want in ((0, text0), (1, text1)):
            got = hashlib.sha256(tokenizer.decode_bytes(ids, render_special=mode == 1)).hexdigest()
            require(got == want, f"decoded text mode {mode} for {options}")

    width = tokenizer.vocabulary_size
    require(width == 128256, "vocabulary width")
    require(len(lines["pieces.sha256"]) == 2, "expected piece digests")
    for mode in (0, 1):
        digest = hashlib.sha256()
        for token in range(width):
            piece = tokenizer.token_bytes(token, render_special=mode == 1)
            digest.update(struct.pack("<i", len(piece)))
            digest.update(piece)
            if mode == 0:
                require(tokenizer.is_end_of_generation(token) == (token in END_OF_GENERATION), f"EOG flag for ID {token}")
        require(digest.hexdigest() == lines["pieces.sha256"][mode], f"vocabulary bytes for mode {mode}")

    encoder.close()
    tokenizer.close()
    print(f"Conformance passed: {len(lines['expected.tsv'])} encodes (also through a remembering encoder), "
          f"{2 * len(lines['expected.tsv'])} decodes, {width} token pieces per mode, every EOG flag.")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    main(*sys.argv[1:])
