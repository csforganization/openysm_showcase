#!/usr/bin/env python3
"""Verify an OpenPGP-signed Showcase release against a pinned public signer."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import zipfile


SHA_LINE = re.compile(rb"([a-f0-9]{64})  (openysm-showcase-(client|server)-fabric-[0-9A-Za-z.+-]+\.jar)")
CORE = "openysm_showcase_core"
TARGET_KEY = "openysm_showcase:target"
SERVER_ZSTD = "META-INF/openysm-showcase/zstd-jni-1.6.0-1.jar"
SERVER_LICENSE = "META-INF/licenses/zstd-jni-BSD-2-Clause.txt"
SERVER_TARGETS = {
    "windows-x64": "win/amd64/libzstd-jni-1.6.0-1.dll",
    "linux-x64": "linux/amd64/libzstd-jni-1.6.0-1.so",
    "macos-x64": "darwin/x86_64/libzstd-jni-1.6.0-1.dylib",
}
# All 38 base JNI classes in com.github.luben:zstd-jni:1.6.0-1, independent of ZIP headers.
BINDINGS_SHA256 = "460091b28f2fd7e8169d87f6677585f2c7c7f4352235b2e9d78e1e13406d08df"
ZSTD_JNI = re.compile(r"zstd[-_]jni|com/github/luben/zstd/", re.IGNORECASE)
CODEC_CLASSES = {f"org/openysm/showcase/internal/zstd/Zstd{kind}Stream.class" for kind in ("Input", "Output")}
CLIENT_NATIVES = {
    f"natives/openysm_showcase/{target}/{library}": target
    for library, targets in {
        "openysm-showcase-core.dll": ("windows-x64",),
        "libopenysm-showcase-core.so": ("linux-x64", "linux-arm64", "android-x64", "android-arm64"),
        "libopenysm-showcase-core.dylib": ("macos-x64", "macos-arm64"),
    }.items() for target in targets
}
LEGACY_CORE_VERSIONS = {f"1.0.0-dev.{n}" for n in range(1, 5)}
NATIVE_LIBRARY = re.compile(r"\.(?:dll|dylib|jnilib|so(?:\.\d+)*)$", re.IGNORECASE)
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


def read_manifest(data, side_filter=None):
    roles = {}
    for line in data.splitlines():
        match = SHA_LINE.fullmatch(line)
        require(match is not None, "Expected a SHA-256 line for a client or server Fabric JAR, with no paths")
        digest, filename, side = (part.decode("ascii") for part in match.groups())
        platform = next((target for target in SERVER_TARGETS if filename.endswith(f"-{target}.jar")), None)
        role = platform if side == "server" and platform else side
        require(role not in roles, f"Repeated {role} entry")
        roles[role] = (filename, digest)
    if side_filter:
        expected = {"client"} if side_filter == "client" else set(SERVER_TARGETS)
        require(roles.keys() == expected, f"Expected exactly the {side_filter} artifacts: {sorted(expected)}")
    else:
        require(roles.keys() in ({"client", "server"}, {"client", *SERVER_TARGETS}),
                "Expected the combined matrix or a historical pair; use --side for independent releases")
    return roles


def archive_files(archive):
    members = [entry.filename for entry in archive.infolist() if not entry.is_dir()]
    require(len(members) == len(set(members)), "Duplicate archive members")
    return members


def native_paths(archive):
    for path in archive_files(archive):
        require(not ZSTD_JNI.search(path), f"Forbidden zstd-jni member: {path}")
        if NATIVE_LIBRARY.search(path):
            yield path
        elif path.lower().endswith(".jar"):
            with zipfile.ZipFile(io.BytesIO(archive.read(path))) as nested:
                for item in native_paths(nested):
                    yield f"{path}!/{item}"


def check_abi(body, platform, path):
    os_name, arch = platform.split("-")
    valid = False
    if os_name in ("linux", "android") and len(body) >= 64:
        machine = 62 if arch == "x64" else 183
        libc = b"libc.so.6\0" if os_name == "linux" else b"libc.so\0"
        valid = (body[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<HH", body, 16) == (3, machine)
                 and libc in body and (os_name != "android" or b"libc.so.6\0" not in body))
    elif os_name == "windows" and len(body) >= 64 and body[:2] == b"MZ":
        pe, = struct.unpack_from("<I", body, 60)
        machine = 0x8664 if arch == "x64" else 0xAA64
        valid = (pe + 26 <= len(body) and body[pe:pe + 4] == b"PE\0\0"
                 and struct.unpack_from("<H", body, pe + 4)[0] == machine
                 and struct.unpack_from("<H", body, pe + 22)[0] & 0x2000 != 0
                 and struct.unpack_from("<H", body, pe + 24)[0] == 0x020B)
    elif os_name == "macos" and len(body) >= 32 and body[:4] == b"\xcf\xfa\xed\xfe":
        machine = 0x01000007 if arch == "x64" else 0x0100000C
        valid = struct.unpack_from("<I", body, 4)[0] == machine and struct.unpack_from("<I", body, 12)[0] == 6
    require(valid, f"Wrong or invalid native binary for {platform}: {path}")


def check_server_codec(jar, target):
    require(jar.read(SERVER_LICENSE).strip(), "Empty zstd-jni license")
    with zipfile.ZipFile(io.BytesIO(jar.read(SERVER_ZSTD))) as codec:
        members = set(archive_files(codec))
        bindings = {name for name in members if name.startswith("com/github/luben/zstd/") and name.endswith(".class")}
        native = SERVER_TARGETS[target]
        require(members == bindings | {native}, f"Wrong private zstd-jni contents for {target}")
        digest = hashlib.sha256()
        for name in sorted(bindings):
            digest.update(name.encode() + b"\0" + hashlib.sha256(codec.read(name)).digest())
        require(digest.hexdigest() == BINDINGS_SHA256, f"Wrong private zstd-jni bindings for {target}")
        check_abi(codec.read(native), target, native)


def inspect_release(directory, roles):
    matrix = "server" not in roles
    core_identity = None
    server_versions = set()
    classes_by_role = {}
    core_classes = set()
    for role, (filename, digest) in roles.items():
        side = "client" if role == "client" else "server"
        target = role if matrix and side == "server" else None
        suffix = f"-{target}" if target else ""
        path = directory / filename
        require(path.is_file() and not path.is_symlink(), f"Missing regular artifact: {filename}")
        with path.open("rb") as stream:
            require(hashlib.file_digest(stream, "sha256").hexdigest() == digest, f"SHA-256 mismatch: {filename}")
            stream.seek(0)
            with zipfile.ZipFile(stream) as jar:
                members = archive_files(jar)
                meta = json.loads(jar.read("fabric.mod.json"))
                require(meta.get("id") == f"openysm_showcase_{side}", f"Wrong Fabric distribution: {filename}")
                release_version = meta.get("version")
                require(release_version and filename == f"openysm-showcase-{side}-fabric-{release_version}{suffix}.jar",
                        f"Version mismatch: {filename}")
                require(meta.get("custom", {}).get(TARGET_KEY) == target, f"Wrong target metadata: {filename}")
                require(meta.get("environment") == ("client" if side == "client" else "*"), f"Wrong environment: {filename}")
                nested = meta["jars"]
                require(len(nested) == 1, f"Expected exactly one embedded core: {filename}")
                entry = nested[0]["file"]
                body = jar.read(entry)
                with zipfile.ZipFile(io.BytesIO(body)) as core:
                    inner = json.loads(core.read("fabric.mod.json"))
                    if matrix and core_identity is None:
                        core_classes = {item for item in archive_files(core) if item.endswith(".class")}
                        require(not list(native_paths(core)), "Embedded core contains platform-native libraries")
                        require(CODEC_CLASSES <= core_classes, "Missing pure Java Zstandard streams in embedded core")
                        require(not any(ZSTD_JNI.search(dep["file"]) for dep in inner["jars"]),
                                "Embedded core still declares zstd-jni")
                version = inner.get("version")
                require(inner.get("id") == CORE and version and meta.get("depends", {}).get(CORE) == "=" + version,
                        f"Wrong embedded core pin: {filename}")
                require(entry == f"META-INF/jars/openysm-showcase-core-{version}.jar", f"Wrong embedded core path: {filename}")
                identity = (version, hashlib.sha256(body).hexdigest())
                if core_identity is None:
                    core_identity = identity
                require(core_identity == identity, "Release JARs do not embed byte-identical cores")
                if not matrix:
                    require(version in LEGACY_CORE_VERSIONS, "Only historical releases may omit the server platform")
                    continue
                require(version not in LEGACY_CORE_VERSIONS, "Platform distributions must not reuse a historical core version")
                # Fabric's single registered JAR was checked above. The server codec is data only.
                expected_jars = {entry, SERVER_ZSTD} if target else {entry}
                require({item for item in members if item.lower().endswith(".jar")} == expected_jars,
                        f"Unexpected outer nested JAR: {filename}")
                classes = {item for item in members if item.endswith(".class")}
                overlap = classes & core_classes
                require(not overlap, f"Side duplicates embedded core classes: {filename}: {', '.join(sorted(overlap))}")
                classes_by_role[role] = classes
                allowed = {SERVER_ZSTD, SERVER_LICENSE} if target else set()
                require(not any(ZSTD_JNI.search(item) for item in members if item not in allowed),
                        f"Forbidden zstd-jni member: {filename}")
                expected = {} if target else CLIENT_NATIVES
                actual = {item for item in members if NATIVE_LIBRARY.search(item)}
                require(actual == expected.keys(), f"Native members mismatch: {filename}")
                for item, platform in expected.items():
                    check_abi(jar.read(item), platform, item)
                if target:
                    check_server_codec(jar, target)
                    server_versions.add(release_version)
    if matrix and server_versions:
        require(len(server_versions) == 1, "Platform server versions differ")
        server_classes = classes_by_role["linux-x64"]
        require(all(classes_by_role[target] == server_classes for target in SERVER_TARGETS), "Platform server class sets differ")
        if "client" in roles:
            overlap = classes_by_role["client"] & server_classes
            require(not overlap, f"Client and server duplicate classes: {', '.join(sorted(overlap))}")
    return core_identity


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True, help="SHA256SUMS beside the release JARs")
    parser.add_argument("--signature", type=Path, help="Detached OpenPGP signature from the project signer")
    parser.add_argument("--public-key", type=Path, help="The project signer's exported public key only")
    parser.add_argument("--fingerprint", help="Full primary fingerprint from an independent trusted source")
    parser.add_argument("--side", choices=("client", "server"), help="Require exactly one side's complete release; omit for the combined compatibility check")
    parser.add_argument("--unsigned-candidates", action="store_true", help="Check candidates without authenticating a release")
    args = parser.parse_args()
    manifest = args.manifest.read_bytes()
    roles = read_manifest(manifest, args.side)
    signature_args = (args.signature, args.public_key, args.fingerprint)
    if args.unsigned_candidates:
        require(not any(signature_args) and "server" not in roles,
                "Unsigned check accepts only the new build matrix and no signing options")
    else:
        require(all(signature_args), "Signed verification requires --signature, --public-key and --fingerprint")
        fingerprint = args.fingerprint.replace(" ", "").upper()
        require(FINGERPRINT.fullmatch(fingerprint), "Enter a full OpenPGP primary fingerprint, not a short key ID")
        signing_key = verify_signature(manifest, args.signature.read_bytes(), args.public_key.read_bytes(), fingerprint)
    core_version, core_digest = inspect_release(args.manifest.parent, roles)
    if args.unsigned_candidates:
        print("Checked unsigned build candidates; no signer was authenticated.")
    else:
        print(f"Verified primary signer: {fingerprint}; signing key: {signing_key}")
    for filename, digest in roles.values():
        print(f"{digest}  {filename}")
    print(f"Embedded core {core_version} ({len(roles)} artifacts): {core_digest}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, zipfile.BadZipFile) as error:
        sys.exit(f"Release verification failed: {error}")
