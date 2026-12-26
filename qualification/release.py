"""Qualify the staged Burr runtime and conformance jars from an empty consumer repository."""
import argparse
import hashlib
import json
import os
import shutil
import subprocess
from pathlib import Path
import runpy
import re
from tempfile import TemporaryDirectory
import zipfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

HERE = Path(__file__).resolve().parent
T0 = runpy.run_path(str(HERE / "t0/verify.py"))


def verify_maven_consumer(work, installed, artifact, version, cache):
    # Only the staged GAV is installed in the new local repository. Resolve Maven's
    # compiler and its build dependencies via a read-only file mirror of a warmed cache.
    project = work / "consumer"
    source = project / "src/main/java"
    source.mkdir(parents=True)
    shutil.copyfile(HERE / "conformance/ConsumerSmoke.java", source / "ConsumerSmoke.java")
    settings = project / "settings.xml"
    settings.write_text("<settings><mirrors><mirror><id>build-cache</id><mirrorOf>*</mirrorOf><url>"
                        + escape(cache.resolve().as_uri()) + "</url></mirror></mirrors></settings>")
    pom = project / "pom.xml"
    pom.write_text(f"""<project><modelVersion>4.0.0</modelVersion>
<groupId>test.burr</groupId><artifactId>consumer</artifactId><version>1</version>
<properties><maven.compiler.release>25</maven.compiler.release></properties>
<dependencies>
  <dependency><groupId>org.dynamisengine</groupId><artifactId>{artifact}</artifactId><version>{version}</version></dependency>
  <dependency><groupId>org.dynamisengine</groupId><artifactId>{artifact}</artifactId><version>{version}</version>
    <classifier>conformance</classifier></dependency>
</dependencies></project>
""")
    subprocess.run([HERE.parent / "mvnw", "-q", "-s", settings, "-f", pom,
                    "-Dmaven.repo.local=" + str(work / "repository"),
                    "org.apache.maven.plugins:maven-compiler-plugin:3.14.1:compile"], cwd=HERE.parent, check=True)
    cp = os.pathsep.join(map(str, (project / "target/classes", installed / f"{artifact}-{version}.jar",
                                  installed / f"{artifact}-{version}-conformance.jar")))
    subprocess.run(["java", "-cp", cp, "ConsumerSmoke", version], cwd=project, check=True)


def qualify(args):
    stage = json.loads((args.stage / "stage.json").read_text())
    revision = stage["source_commit"]
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("Expected a full staged Git revision")
    # Changes to evidence documents can follow the candidate. Executed checks must be from its revision.
    harness = ["release.py", "t0/verify.py", "t0/PromptParity.java", "t0/manifest.json", "t0/oracle-receipt.json",
               "scalar/verify.py", "scalar/ScalarParity.java", "scalar/BurrSubject.java", "scalar/ExportDefinition.java",
               "scalar/identity_vectors.py", "scalar/identity-vector.json", "conformance/ConsumerSmoke.java"]
    for name in harness:
        expected = hashlib.sha256(T0["blob"](HERE.parent, revision, "qualification/" + name)).hexdigest()
        T0["check"](T0["file_hash"](HERE / name), expected, "qualification harness " + name)
    _, artifact, version = stage["coordinates"].split(":")
    base = f"{artifact}-{version}"
    jar, suite, bundle = base + ".jar", base + "-conformance.jar", base + "-maven.zip"
    sums = stage["sha256"]
    if set(sums) != {jar, suite, bundle}:
        raise ValueError("Incomplete release asset set")
    checkfile = "".join(f"{sums[name]}  {name}\n" for name in sorted(sums))
    T0["check"]((args.stage / "SHA256SUMS").read_text(), checkfile, "release checksum inventory")
    for name, expected in sums.items():
        T0["check"](T0["file_hash"](args.stage / name), expected, name)
    prefix = f"{base}/repository/org/dynamisengine/{artifact}/{version}/"
    with TemporaryDirectory() as tmp:
        work = Path(tmp)
        # Match EI's empty-repository install convention. Verify the POM from the source revision.
        installed = work / "repository/org/dynamisengine" / artifact / version
        installed.mkdir(parents=True)
        with zipfile.ZipFile(args.stage / bundle) as archive:
            pom = base + ".pom"
            for name in (jar, suite, pom):
                data = archive.read(prefix + name)
                if name == pom:
                    T0["check"](ET.fromstring(data).findtext("{*}version"), version, "Maven coordinates")
                    T0["check"](data, T0["blob"](HERE, revision, "pom.xml"), "release POM")
                else:
                    T0["check"](hashlib.sha256(data).hexdigest(), sums[name], "installed " + name)
                (installed / name).write_bytes(data)
        for name in (jar, suite):
            with zipfile.ZipFile(installed / name) as artifact:
                lines = artifact.read("META-INF/MANIFEST.MF").decode().splitlines()
            if "Burr-Source-Revision: " + revision not in lines or "Implementation-Version: " + version not in lines:
                raise ValueError("Incorrect packaged source or version: " + name)
        verify_maven_consumer(work, installed, artifact, version, args.maven_cache)
        args.candidate = installed / jar
        args.suite = installed / suite
        args.version = version
        args.revision = revision
        T0["run"](args, work)
        report = json.loads(args.report.read_text())
        report.update({"maven_install": "empty local repository, file-only build dependency mirror",
                       "consumer_smoke": "passed", "bundle_sha256": sums[bundle],
                       "historical_capture_hashes_verified": len(T0["MANIFEST"]["capture_files"])})
        args.report.write_text(json.dumps(report, indent=2) + "\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ("stage", "ei", "gpu", "model", "engine-jar", "kernels-jar", "oracle", "fixtures", "maven-cache", "report"):
        parser.add_argument("--" + flag, type=Path, required=True)
    args = parser.parse_args()
    qualify(args)
