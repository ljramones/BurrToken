"""Stage two clean offline builds of a committed Burr revision. Never publishes artifacts."""
import argparse
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def run(*args, cwd=None):
    subprocess.run(args, cwd=cwd, check=True)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def archive(path, entries, timestamp):
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as out:
        for name, value in sorted(entries.items()):
            info = zipfile.ZipInfo(name, timestamp)
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            out.writestr(info, value.read_bytes() if isinstance(value, Path) else value, zipfile.ZIP_DEFLATED)


def build(root, dest, source, opts):
    pom = ET.parse(root / "pom.xml").getroot()
    version, artifact = pom.findtext("{*}version"), pom.findtext("{*}artifactId")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Staging requires immutable Maven coordinates")
    stamp = datetime.fromisoformat(pom.findtext("{*}properties/{*}project.build.outputTimestamp")).utctimetuple()[:6]
    base = f"{artifact}-{version}"
    name = base + ".jar"
    command = [root / "mvnw", "-o", "-q", f"-Dburr.source.revision={source}"]
    if opts.maven_cache:
        command.append("-Dmaven.repo.local=" + str(opts.maven_cache.resolve()))
    run(*command, "clean", "verify", cwd=root)
    dest.mkdir()
    runtime = dest / name
    shutil.copyfile(root / "target" / name, runtime)
    with zipfile.ZipFile(runtime) as jar:
        manifest = jar.read("META-INF/MANIFEST.MF").decode().splitlines()
    for line in ("Implementation-Version: " + version, "Automatic-Module-Name: org.dynamisengine.burrtoken",
                 "Burr-Source-Revision: " + source):
        if line not in manifest:
            raise ValueError("Missing runtime manifest entry " + line)
    dependencies = subprocess.check_output(["jdeps", "--print-module-deps", runtime], text=True).strip()
    # The Vector API module is optional at run time. Without it the runtime uses its scalar path.
    if dependencies != "java.base,jdk.incubator.vector":
        raise ValueError("Unexpected runtime dependencies: " + dependencies)

    q = root / "qualification"
    classes = root / "target/conformance"
    classes.mkdir()
    run("javac", "--release", "25", "-d", classes, q / "conformance/ConformanceSuite.java")
    inputs = root / "target/inputs.tsv"
    run(sys.executable, "-B", q / "oracle/cases.py", inputs)
    frozen = json.loads((q / "t0/oracle-receipt.json").read_text())
    if sha(inputs) != frozen["inputs_sha256"]:
        raise ValueError("Public case generation differs from the pinned inputs")
    suite = dest / (base + "-conformance.jar")
    content = {f.relative_to(classes).as_posix(): f for f in classes.rglob("*.class")}
    content.update({
        "META-INF/MANIFEST.MF": ("Manifest-Version: 1.0\r\nAutomatic-Module-Name: org.dynamisengine.burrtoken.conformance\r\n"
                                 f"Implementation-Version: {version}\r\nBurr-Source-Revision: {source}\r\n\r\n").encode(),
        "burr-suite/inputs.tsv": inputs, "burr-suite/expected.tsv": q / "conformance/expected.tsv",
        "burr-suite/utf8-cases.tsv": q / "conformance/utf8-cases.tsv",
        "burr-suite/pieces.sha256": ("\n".join(frozen["token_pieces_sha256"]) + "\n").encode(),
        "burr-suite/identity-vector.json": q / "scalar/identity-vector.json",
        "burr-suite/oracle-receipt.json": q / "t0/oracle-receipt.json",
        "README.md": q / "conformance/README.md", "regenerate/freeze.py": q / "conformance/freeze.py",
        "regenerate/utf8_cases.py": q / "conformance/utf8_cases.py",
        "src/ConformanceSuite.java": q / "conformance/ConformanceSuite.java",
    })
    for file in (q / "oracle").iterdir():
        if file.is_file():
            content["regenerate/" + file.name] = file
    resources = root / "src/main/resources"
    for file in resources.rglob("*"):
        if file.is_file():
            content[file.relative_to(resources).as_posix()] = file
    archive(suite, content, stamp)

    prefix = f"{base}/repository/org/dynamisengine/{artifact}/{version}/"
    bundle = dest / (base + "-maven.zip")
    archive(bundle, {prefix + name: runtime, prefix + suite.name: suite,
                     prefix + base + ".pom": root / "pom.xml"}, stamp)
    sums = {asset.name: sha(asset) for asset in (runtime, suite, bundle)}
    (dest / "SHA256SUMS").write_text("".join(f"{sums[k]}  {k}\n" for k in sorted(sums)))
    return sums


def stage(args):
    source = subprocess.check_output(["git", "-C", ROOT, "rev-parse", "--verify", args.revision + "^{commit}"],
                                     text=True).strip()
    out = args.output.resolve()
    if out.exists():
        raise ValueError("Choose a new output directory to preserve the staged candidate")
    out.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=out.parent, prefix=".burr-stage-") as tmp:
        tmp = Path(tmp)
        snapshot = tmp / "source.zip"
        run("git", "-C", ROOT, "archive", "--format=zip", "-o", snapshot, source)
        with zipfile.ZipFile(snapshot) as src:
            for item in src.infolist():
                if not item.is_dir() and re.search(rb"/(?:Users|home)/[^/\s]+/", src.read(item)):
                    raise ValueError("Home path in " + item.filename)
            outputs = []
            for label in ("a", "b"):
                root = tmp / ("build-" + label)
                src.extractall(root)
                (root / "mvnw").chmod(0o755)
                outputs.append(build(root, tmp / label, source, args))
        if outputs[0] != outputs[1] or (tmp / "a/SHA256SUMS").read_bytes() != (tmp / "b/SHA256SUMS").read_bytes():
            raise ValueError("Clean builds produced different release bytes")
        run(sys.executable, args.leak_scanner, tmp / "a")
        pom = ET.parse(tmp / "build-a/pom.xml").getroot()
        report = {"source_commit": source, "coordinates": "org.dynamisengine:" + pom.findtext("{*}artifactId") + ":"
            + pom.findtext("{*}version"), "sha256": outputs[0], "clean_builds": 2,
            "runtime_modules": ["java.base"], "optional_modules": ["jdk.incubator.vector"], "home_path_check": "passed", "release_leak_scan": "passed",
            "leak_scanner_sha256": sha(args.leak_scanner)}
        (tmp / "a/stage.json").write_text(json.dumps(report, indent=2) + "\n")
        (tmp / "a").rename(out)
    print((out / "SHA256SUMS").read_text(), end="")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--revision", default="HEAD")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--maven-cache", type=Path)
    parser.add_argument("--leak-scanner", required=True, type=Path)
    stage(parser.parse_args())
