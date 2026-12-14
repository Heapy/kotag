#!/usr/bin/env python3
"""Verify the exact signed ZIP before submitting it to Maven Central."""

import argparse
import hashlib
import io
import json
import lzma
from pathlib import Path
import subprocess
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]
MODULES = ("kotag", "kotag-jvm", "kotag-sanitizer", "kotag-sanitizer-jvm")
TARGETS = {
    "iosArm64", "iosSimulatorArm64", "js", "linuxArm64", "linuxX64", "macosArm64", "mingwX64",
    "tvosArm64", "tvosSimulatorArm64", "wasmJs", "wasmWasi", "watchosArm64", "watchosDeviceArm64",
    "watchosSimulatorArm64",
}
CHECKSUMS = ("md5", "sha1", "sha256", "sha512")


def artifacts(version):
    for module in MODULES:
        stem = f"io/heapy/kotag/{module}/{version}/{module}-{version}"
        for suffix in (".pom", ".module", "-sources.jar", "-javadoc.jar"):
            yield stem + suffix
        if module.endswith("-jvm"):
            yield stem + ".jar"
        else:
            yield stem + ".kar.xz"
            yield stem + "-kotlin-tooling-metadata.json"


def check_contents(name, data):
    if name.endswith(".kar.xz"):
        with zipfile.ZipFile(io.BytesIO(lzma.decompress(data))) as archive:
            targets = {p.split("/")[1] for p in archive.namelist()
                       if p.startswith("platform/") and p.endswith("/default/manifest")}
            if targets != TARGETS:
                raise SystemExit(f"{name} has unexpected or missing targets: {sorted(targets ^ TARGETS)}")
            archive.read("metadata/commonMain/default/manifest")
            json.loads(archive.read("manifest.json"))
            if archive.testzip() is not None:
                raise SystemExit(f"Corrupt Kotlin Archive: {name}")
    elif name.endswith(".jar"):
        with zipfile.ZipFile(io.BytesIO(data)) as jar:
            for filename in ("LICENSE", "NOTICE"):
                if jar.read("META-INF/" + filename) != (ROOT / filename).read_bytes():
                    raise SystemExit(f"Incorrect {filename} in {name}")
            if name.endswith("-javadoc.jar"):
                jar.read("index.html")
            if name.endswith("-sources.jar") and not any(p.endswith(".kt") for p in jar.namelist()):
                raise SystemExit(f"No Kotlin sources in {name}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fingerprint", help="Full fingerprint of the trusted publishing key")
    args = parser.parse_args()
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("version="))
    path = ROOT / "build" / "distributions" / f"kotag-{version}-central.zip"
    payloads = list(artifacts(version))
    expected = {p + suffix for p in payloads for suffix in ("", ".asc", ".md5", ".sha1", ".sha256", ".sha512")}
    with zipfile.ZipFile(path) as bundle, tempfile.TemporaryDirectory() as tmp:
        entries = [item.filename for item in bundle.infolist() if not item.is_dir()]
        if len(entries) != len(expected) or set(entries) != expected:
            raise SystemExit(f"Duplicate or unexpected bundle layout. Differences: {sorted(expected ^ set(entries))}")
        signature = Path(tmp) / "signature.asc"
        for name in payloads:
            data = bundle.read(name)
            for algorithm in CHECKSUMS:
                if hashlib.new(algorithm, data).hexdigest() != bundle.read(name + "." + algorithm).decode().strip():
                    raise SystemExit(f"Incorrect {algorithm} for {name}")
            signature.write_bytes(bundle.read(name + ".asc"))
            result = subprocess.run(
                ["gpg", "--batch", "--no-auto-key-retrieve", "--status-fd=1", "--verify", str(signature), "-"],
                input=data, capture_output=True,
            )
            signers = {line.split()[-1] for line in result.stdout.decode().splitlines()
                       if line.startswith("[GNUPG:] VALIDSIG ")}
            if result.returncode or signers != {args.fingerprint.upper()}:
                raise SystemExit(f"Invalid or unexpected signature for {name}. {result.stderr.decode()}")
            check_contents(name, data)
    print(f"Verified {len(payloads)} signed files and {len(payloads) * len(CHECKSUMS)} checksums in {path}")


if __name__ == "__main__":
    main()
