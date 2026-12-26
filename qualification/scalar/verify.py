"""Compare a standalone Burr jar to a fresh pinned oracle using T0's verified inputs."""
import hashlib
import json
import os
from pathlib import Path
import runpy
import re
import zipfile
import subprocess
import sys
import platform

HERE = Path(__file__).resolve().parent
PACKAGE = "org.dynamisengine.nn.inference.llama31metal"


def check_altered_classifier(work, cp, src, changed_identity):
    # In a disposable class directory, make ASCII digits letters. Keep the actual jar and oracle intact.
    original = "131, 132, 194, 232,"
    text = src.read_text()
    if text.count(original) != 1:
        raise ValueError("Cannot locate the pinned ASCII digit transition")
    mutant = work / "mutant"
    mutant.mkdir()
    source = mutant / src.name
    source.write_text(text.replace(original, "131, 132, 193, 232,"))
    subprocess.run(["javac", "--release", "25", "-d", mutant, source], check=True)
    run = subprocess.run(["java", "-cp", str(mutant) + os.pathsep + cp, "ScalarParity", work, "--check-classifier", changed_identity],
                         text=True, capture_output=True)
    mismatch = re.search(r"AssertionError: ([^\n]+ first differing ID at \d+)", run.stderr)
    if run.returncode == 0 or not mismatch:
        raise ValueError("Classifier negative control failed to detect an ordered-ID difference: " + run.stderr)
    print("Altered classifier detected: " + mismatch[1])
    return mismatch[1]


def qualify(work, model, oracle, jar, engine_cp, suite=None, version=None, revision=None):
    oracle = oracle.resolve()
    jar = jar.resolve()
    frozen = json.loads((HERE.parent / "t0/oracle-receipt.json").read_text())
    oracle_build = json.loads((oracle / "build-manifest.json").read_text())
    # The T0 verifier checks the tool digests, checkpoint, receipt and table first.
    subprocess.run(["javac", "--release", "25", "-cp", engine_cp, "-d", work, HERE / "ExportDefinition.java"], check=True)
    subprocess.run(["java", "-cp", engine_cp, PACKAGE + ".ExportDefinition", model, work / "definition.bin"], check=True)
    for name in ("oracle.cpp", "character_ranges.cpp", "cases.py"):
        portable = HERE.parent / "oracle" / name
        historical = work / "src/test/tokenizer" / name
        if portable.read_bytes() != historical.read_bytes():
            raise ValueError(f"Portable {name} differs from the T0 revision")
    subprocess.run([sys.executable, "-B", HERE.parent / "oracle/cases.py", work / "inputs"], check=True)
    with (work / "oracle.log").open("wb") as log:
        subprocess.run([oracle / "tools/tokenizer-oracle", model, work / "inputs", work], check=True, stderr=log)
    for path, expected in (("inputs", frozen["inputs_sha256"]), ("oracle.tsv", frozen["oracle_rows_sha256"]),
                           ("pieces0.bin", frozen["token_pieces_sha256"][0]), ("pieces1.bin", frozen["token_pieces_sha256"][1])):
        if hashlib.sha256((work / path).read_bytes()).hexdigest() != expected:
            raise ValueError(f"Fresh reference differs from the frozen {path}")

    transitions = [int(line) for line in subprocess.check_output([oracle / "tools/character-ranges"]).splitlines()]
    vectors = runpy.run_path(str(HERE / "identity_vectors.py"))["vectors"]((work / "definition.bin").read_bytes(), transitions)
    expected_id = vectors.pop("qualified")
    pins = json.loads((HERE / "identity-vector.json").read_text())
    if expected_id != pins["definition_id"] or pins["variants"] != vectors:
        raise ValueError("Independent identity vectors differ from the frozen values")
    (work / "variants.properties").write_text("".join(f"{k}={v}\n" for k, v in vectors.items()))
    classes = work / "standalone"
    classes.mkdir()
    packaged = [jar, classes]
    sources = [HERE / "ScalarParity.java"]
    if suite:
        packaged.append(suite.resolve())
        sources.append(HERE / "BurrSubject.java")
    cp = os.pathsep.join(map(str, packaged))
    subprocess.run(["javac", "--release", "25", "-cp", cp, "-d", classes, *sources], check=True)
    if version is None:
        with zipfile.ZipFile(jar) as runtime:
            metadata = runtime.read("META-INF/MANIFEST.MF").decode().splitlines()
        version = next(line.split(": ", 1)[1] for line in metadata if line.startswith("Implementation-Version: "))
    subprocess.run(["java", "-cp", cp, "ScalarParity", work, expected_id, version], check=True)
    if suite:
        # From 1.1.0 the replay includes byte input; run it on the scalar path and on the Vector API path.
        for flags in ([], ["--add-modules", "jdk.incubator.vector"]):
            subprocess.run(["java", *flags, "-cp", cp, "BurrSubject", work, expected_id], check=True)
    if revision:
        # Revisions before 1.0.0 keep the source under the old package directory.
        src = work / "Llama3CharacterClasses.java"
        for package in ("burrtoken", "burr"):
            shown = subprocess.run(["git", "-C", HERE, "show", f"{revision}:src/main/java/org/dynamisengine/{package}/Llama3CharacterClasses.java"],
                                   capture_output=True)
            if shown.returncode == 0:
                src.write_bytes(shown.stdout)
                break
        else:
            raise SystemExit("No Llama3CharacterClasses.java at " + revision)
    else:
        src = HERE.parents[1] / "src/main/java/org/dynamisengine/burrtoken/Llama3CharacterClasses.java"
    classifier_failure = check_altered_classifier(work, cp, src, vectors["altered_range"])
    return {"environment": {"java": subprocess.check_output(["java", "--version"], text=True).splitlines()[0],
                            "python": platform.python_version(), "machine": platform.machine()},
            "stream_comparisons": "every oracle row in both display modes; single-ID and seeded chunkings; all splits up to 16 IDs",
            "source_commit": revision, "version": version,
            "native_comparison": "fresh", "portable_replay": "passed" if suite else "not requested",
            "suite_sha256": hashlib.sha256(suite.read_bytes()).hexdigest() if suite else None,
            "negative_controls": {"swapped_ids_index": 1, "wrong_bos_index": 0, "swapped_control_index": 0, "altered_native_piece_byte": 0,
                                  "altered_character_range": classifier_failure, "incompatible_definition": "IDENTITY_MISMATCH" if suite else "not requested"},
            "failures": 0, "required_cases_skipped": 0,
            "stream_comparison_count": int((work / "stream-comparisons.txt").read_text()),
            "engine_revision": json.loads((HERE.parent / "t0/manifest.json").read_text())["ei_commit"],
            "model_sha256": frozen["checkpoint_sha256"], "prepared_options": {"add_bos": [False, True],
            "parse_special": [False, True], "render_special": [False, True]},
            "definition_id": expected_id, "jar_sha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
            "oracle_commit": oracle_build["commit"], "oracle_rows_sha256": frozen["oracle_rows_sha256"],
            "encode_comparisons": 2660, "decode_comparisons": 5320, "pieces_per_mode": 128256,
            "ledger_lengths": [4224, 32896]}
