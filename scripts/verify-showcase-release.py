#!/usr/bin/env python3
"""Verify an OpenPGP-signed Showcase installation pair against a pinned public signer."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile


SHA_LINE = re.compile(rb"([a-f0-9]{64})  (openysm-showcase-(client|server)-fabric-[0-9A-Za-z.+-]+\.jar)")
CORE = "openysm_showcase_core"
FINGERPRINT = re.compile(r"(?:[A-F0-9]{40}|[A-F0-9]{64})")
INVALID_STATUS = {"BADSIG", "ERRSIG", "NO_PUBKEY", "EXPSIG", "EXPKEYSIG", "REVKEYSIG", "KEYEXPIRED", "SIGEXPIRED"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def execute(argv):
    result = subprocess.run(argv, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, check=False,
                            env={**os.environ, "LC_ALL": "C"})
    if result.returncode:
        raise ValueError(f"{argv[0]} exited {result.returncode}: {result.stderr.strip()}")
    return result.stdout


def primary_fingerprints(listing):
    pending = False
    seen = []
    for line in listing.splitlines():
        parts = line.split(":")
        if parts[0] in ("sec", "ssb"):
            raise ValueError("Expected only a public release key")
        if parts[0] == "pub":
            pending = True
        elif parts[0] == "fpr" and pending:
            seen.append(parts[9].upper())
            pending = False
    return seen


def verify_signature(manifest, signature, public_key, fingerprint):
    # Use an isolated home and copy only checked bytes. Do not import anything into the user's keyring.
    with tempfile.TemporaryDirectory(prefix="showcase-release-verification-") as folder:
        home = Path(folder)
        checksums, receipt, key = (home / name for name in ("SHA256SUMS", "SHA256SUMS.asc", "release-pubkey.asc"))
        checksums.write_bytes(manifest)
        receipt.write_bytes(signature)
        key.write_bytes(public_key)
        gpg = ["gpg", "--batch", "--no-options", "--homedir", str(home), "--no-autostart"]
        shown = execute([*gpg, "--with-colons", "--with-fingerprint", "--show-keys", str(key)])
        require(primary_fingerprints(shown) == [fingerprint], "Public key must contain exactly the pinned primary fingerprint")
        ring = home / "trusted.gpg"
        execute([*gpg, "--dearmor", "--output", str(ring), str(key)])
        status = execute(["gpgv", "--homedir", str(home), "--keyring", str(ring), "--status-fd", "1",
                          str(receipt), str(checksums)])
        rows = [line.removeprefix("[GNUPG:] ").split() for line in status.splitlines() if line.startswith("[GNUPG:] ")]
        require(not any(row[0] in INVALID_STATUS for row in rows), "GnuPG marked the release signature invalid")
        signed = [row for row in rows if row[0] == "VALIDSIG"]
        require(len(signed) == 1 and len(signed[0]) > 10 and signed[0][-1].upper() == fingerprint,
                "Expected exactly one signature by the pinned primary key or its signing subkey")
        return signed[0][1]


def read_manifest(data):
    roles = {}
    for line in data.splitlines():
        match = SHA_LINE.fullmatch(line)
        require(match is not None, "Expected a SHA-256 line for a client or server Fabric JAR, with no paths")
        digest, filename, side = (part.decode("ascii") for part in match.groups())
        require(side not in roles, f"Repeated {side} entry")
        roles[side] = (filename, digest)
    require(set(roles) == {"client", "server"}, "Manifest must contain exactly one client JAR and one server JAR")
    return roles


def inspect_pair(directory, roles):
    cores = {}
    for side, (filename, digest) in roles.items():
        path = directory / filename
        require(path.is_file() and not path.is_symlink(), f"Missing regular artifact: {filename}")
        with path.open("rb") as stream:
            require(hashlib.file_digest(stream, "sha256").hexdigest() == digest, f"SHA-256 mismatch: {filename}")
            stream.seek(0)
            with zipfile.ZipFile(stream) as jar:
                meta = json.loads(jar.read("fabric.mod.json"))
                require(meta.get("id") == f"openysm_showcase_{side}", f"Wrong Fabric distribution: {filename}")
                require(filename == f"openysm-showcase-{side}-fabric-{meta.get('version')}.jar", f"Version mismatch: {filename}")
                require(meta.get("environment") == ("client" if side == "client" else "*"), f"Wrong environment: {filename}")
                nested = meta["jars"]
                require(len(nested) == 1, f"Expected exactly one embedded core: {filename}")
                entry = nested[0]["file"]
                body = jar.read(entry)
                with zipfile.ZipFile(io.BytesIO(body)) as core:
                    inner = json.loads(core.read("fabric.mod.json"))
                version = inner.get("version")
                require(inner.get("id") == CORE and version and meta.get("depends", {}).get(CORE) == "=" + version,
                        f"Wrong embedded core pin: {filename}")
                require(entry == f"META-INF/jars/openysm-showcase-core-{version}.jar", f"Wrong embedded core path: {filename}")
                cores[side] = (version, hashlib.sha256(body).hexdigest())
    require(cores["client"] == cores["server"], "The two signed release JARs do not embed byte-identical cores")
    return cores["client"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True, help="Signed SHA256SUMS beside both .jar files")
    parser.add_argument("--signature", type=Path, required=True, help="Detached OpenPGP signature from the project signer")
    parser.add_argument("--public-key", type=Path, required=True, help="The project signer's exported public key only")
    parser.add_argument("--fingerprint", required=True, help="Full primary fingerprint from an independent trusted source")
    args = parser.parse_args()
    fingerprint = args.fingerprint.replace(" ", "").upper()
    require(FINGERPRINT.fullmatch(fingerprint), "Enter a full OpenPGP primary fingerprint, not a short key ID")
    manifest = args.manifest.read_bytes()
    roles = read_manifest(manifest)
    signing_key = verify_signature(manifest, args.signature.read_bytes(), args.public_key.read_bytes(), fingerprint)
    core_version, core_digest = inspect_pair(args.manifest.parent, roles)
    print(f"Verified primary signer: {fingerprint}; signing key: {signing_key}")
    for filename, digest in roles.values():
        print(f"{digest}  {filename}")
    print(f"Identical embedded core {core_version}: {core_digest}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile) as error:
        sys.exit(f"Release verification failed: {error}")
