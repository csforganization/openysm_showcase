#!/usr/bin/env python3
"""Run the isolated release-smoke client/server compatibility matrix."""

import argparse
from hashlib import sha256
from concurrent.futures import ThreadPoolExecutor, as_completed
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile


ROOT = Path(__file__).resolve().parents[2]
RUNNER = Path(__file__).with_name("run.py")
RELEASES = ROOT / "dist/releases"
FLOOR = (1, 2, 6)
# Only after publication, pin each side's SHA256SUMS digest from its verified release receipt.
# A stable-looking tag alone does not make an artifact a formal release.
FORMAL = {
    "client": {"1.2.6": "8f155833a3fa9d2c7219bcd1b8756561a7b811d0b20c2c4ae5edacfd89cf9069"},
    "server": {"1.2.6": "2a048581cb72f9548866c7ee333ce6eff833b5635928577cfcc2fd4e6776e4df"},
}
VERSION = r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}"


def version_key(version):
    if not re.fullmatch(VERSION, version):
        raise ValueError(f"Expected a formal release version: {version}")
    return tuple(map(int, version.split(".")))


def require_supported(jar, side, expected_version=None):
    """Keep archived negative-test fixtures out of current-pair and persistence checks."""
    try:
        with zipfile.ZipFile(jar) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata["id"] != "openysm_showcase_" + side:
            raise ValueError(f"Incorrect Showcase {side} JAR")
        version, _, target = metadata["version"].partition("+")
    except (zipfile.BadZipFile, KeyError, TypeError, AttributeError) as error:
        raise ValueError(f"Invalid {side} distribution metadata") from error
    if version_key(version) < FLOOR:
        raise ValueError(f"Only 1.2.6 or later may be used for positive tests ({side} {version})")
    if expected_version is not None and (version != expected_version or target != "mc26.2"):
        raise ValueError(f"Release metadata mismatch for {side} {expected_version}+mc26.2")


def archived(side, version, manifest_digest, root):
    suffix = "-linux-x64" if side == "server" else ""
    # The first split client is kept under the historical combined tag for checking channel isolation only.
    folder = root / ("showcase-1.2.0" if side == "client" and version == "1.2.0" else f"showcase-{side}-{version}")
    path = folder / f"openysm-showcase-{side}-fabric-{version}+mc26.2{suffix}.jar"
    manifest = (folder / "SHA256SUMS").read_bytes()
    if sha256(manifest).hexdigest() != manifest_digest:
        raise ValueError(f"Release manifest mismatch: {folder}")
    checksums = [line.split(maxsplit=1) for line in manifest.decode().splitlines() if line]
    matches = [digest for digest, name in checksums if name == path.name]
    if len(matches) != 1 or sha256(path.read_bytes()).hexdigest() != matches[0]:
        raise ValueError(f"Release checksum mismatch: {path}")
    return path


def matrix(client, server, formal, tags, root):
    for side, path in (("client", client), ("server", server)):
        if not path.is_file():
            raise FileNotFoundError(f"Missing matrix artifact: {path}")
        require_supported(path, side)
    for tag in tags:
        match = re.fullmatch(rf"showcase-(client|server)-({VERSION})", tag)
        if match:
            side, version = match.groups()
            if version_key(version) >= FLOOR and version not in formal[side]:
                raise ValueError(f"Check publication status of {tag} and update FORMAL before acceptance")
    cases = [("current", client, server)]
    for side in ("client", "server"):
        history = formal[side]
        if history and "1.2.6" not in history:
            raise ValueError(f"Missing 1.2.6 {side} baseline")
        for version in sorted(history, key=version_key):
            if version_key(version) < FLOOR:
                raise ValueError(f"Pre-baseline release in FORMAL: {version}")
            path = archived(side, version, history[version], root)
            require_supported(path, side, version)
            cases.append((f"client-{version}", path, server) if side == "client"
                         else (f"server-{version}", client, path))
    return cases


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client", type=Path, required=True, help="Current client JAR")
    parser.add_argument("--server", type=Path, required=True, help="Current Linux x64 server JAR")
    parser.add_argument("--max-workers", type=int, default=1, help="Maximum simultaneous isolated JVM pairs (default: 1)")
    parser.add_argument("--gradle-home", type=Path, help="Populated Gradle/Loom cache home passed to each worker")
    parser.add_argument("--jdk", type=Path, help="JDK 25 home passed to each worker")
    parser.add_argument("--xvfb", help="Xvfb executable passed to each worker")
    parser.add_argument("--timeout", type=int, default=240)
    args = parser.parse_args()
    if args.max_workers < 1:
        parser.error("--max-workers must be positive")
    if args.max_workers > 1 and os.environ.get("OPENYSM_TEST_SERIAL") == "1":
        parser.error("OPENYSM_TEST_SERIAL requires --max-workers 1")
    tags = subprocess.check_output(["git", "tag", "--list", "showcase-*-*"], cwd=ROOT, text=True).splitlines()
    try:
        cases = matrix(args.client.resolve(), args.server.resolve(), FORMAL, tags, RELEASES)
    except (ValueError, OSError) as error:
        parser.error(str(error))

    shared = [sys.executable, "-B", str(RUNNER)]
    if args.max_workers == 1:
        shared.append("--single-client")
    if args.gradle_home:
        shared += ["--gradle-home", str(args.gradle_home)]
    if args.jdk:
        shared += ["--jdk", str(args.jdk)]
    if args.xvfb:
        shared += ["--xvfb", args.xvfb]
    shared += ["--timeout", str(args.timeout)]

    def invoke(pair):
        label, client, server = pair
        command = [*shared, "--mod", str(client), "--server-mod", str(server),
                   "--release-smoke", "--compat-pair", "current", "--native"]
        print(f"START {label}: client={client.name}; server={server.name}", flush=True)
        result = subprocess.run(command, cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        return label, result.returncode, result.stdout

    failures = []
    with ThreadPoolExecutor(max_workers=args.max_workers) as pool:
        futures = [pool.submit(invoke, pair) for pair in cases]
        for future in as_completed(futures):
            label, code, output = future.result()
            print(f"===== {label} {'PASS' if code == 0 else 'FAIL'} =====", flush=True)
            print(output.rstrip(), flush=True)
            if code:
                failures.append(label)
    if failures:
        return 1
    print(f"COMPATIBILITY MATRIX PASS ({len(cases)} pairs).", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
