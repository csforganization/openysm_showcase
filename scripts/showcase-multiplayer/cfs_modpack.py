#!/usr/bin/env python3
"""Stage a read-only snapshot of the CFS 26.2 mods directory for each runtime side."""

import argparse
from dataclasses import dataclass
import hashlib
from io import BytesIO
import json
from pathlib import Path
import shutil
import sys
import zipfile


MINECRAFT = "26.2"
LOADER = "0.20.1"
API = "0.161.2+26.2"
MAID = "touhoulittlemaid-liequan"
SIDES = ("client", "server")
MANIFEST = "cfs-modpack.json"
SHOWCASE = {"openysm_showcase", "openysm_showcase_client", "openysm_showcase_server", "openysm_showcase_core"}
BUILTINS = {"minecraft", "java", "fabricloader", "mixinextras"}
ZSTD_CONFIG = Path("config/zstdnet-server.properties")
ZSTD_DIRECT = b"enabled=false\nauto_takeover=false\nvoice_chat_passthrough=false\n"
# These specific universal-declared builds only activate client entrypoints/GUI
# tweaks. Audited external consumers in this pack use them for client screens.
CLIENT_GUI = {
    "cloth-config": ("c867b1afb77f87a8b9cddd585aea1369678f1502dcc4a9d4d4d9002bef8c525d",
                     "only client/Mod Menu entrypoints and client-only access widener; no server consumer"),
    "yet_another_config_lib_v3": ("21c0bafcc789a38b3c6d6243e9b01287170888ec0d4598c2b67b245e1a67416a",
                                "only client entrypoint, GUI mixins and client class tweaks; no server consumer"),
}


@dataclass(frozen=True)
class Jar:
    path: Path
    metadata: dict
    nested: tuple
    sha256: str

    @property
    def id(self):
        return self.metadata["id"]

    @property
    def environment(self):
        return self.metadata.get("environment", "*")

    def record(self):
        return {"id": self.id, "version": self.metadata["version"], "filename": self.path.name,
                "environment": self.environment, "sha256": self.sha256}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def read_metadata(archive, location):
    # Fabric Loader accepts unescaped control characters in e.g. the EMF/ETF
    # descriptions. Inventory these JARs as-is, without repacking them.
    metadata = json.loads(archive.read("fabric.mod.json"), strict=False)
    if metadata.get("environment", "*") not in ("*", *SIDES):
        raise RuntimeError(f"Unknown Fabric environment in {location}")
    if not all(isinstance(metadata.get(key), str) and metadata[key] for key in ("id", "version")):
        raise RuntimeError(f"Missing Fabric id or version in {location}")
    return metadata


def nested_metadata(archive, metadata, location):
    for entry in metadata.get("jars", ()):
        name = entry["file"]
        nested_location = f"{location}!/{name}"
        with zipfile.ZipFile(BytesIO(archive.read(name))) as nested:
            if "fabric.mod.json" not in nested.namelist():
                continue
            child = read_metadata(nested, nested_location)
            yield child, tuple(nested_metadata(nested, child, nested_location))


def inspect_jar(path):
    if path.is_symlink() or not path.is_file():
        raise RuntimeError(f"Expected a regular CFS JAR, not a link: {path}")
    # Read metadata and hash from the same open input; staging rechecks the hash.
    try:
        with path.open("rb") as stream:
            sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
            stream.seek(0)
            with zipfile.ZipFile(stream) as archive:
                metadata = read_metadata(archive, path)
                nested = tuple(nested_metadata(archive, metadata, path))
    except (ValueError, KeyError, zipfile.BadZipFile) as error:
        raise RuntimeError(f"Invalid CFS mod metadata in {path}: {error}") from error
    return Jar(path, metadata, nested, sha256)


def provided_ids(metadata, nested, side):
    if side is None or metadata.get("environment", "*") in ("*", side):
        yield metadata["id"]
        yield from metadata.get("provides", ())
        for child, grandchildren in nested:
            yield from provided_ids(child, grandchildren, side)


def providers(jars, side=None):
    return {mod_id for jar in jars for mod_id in provided_ids(jar.metadata, jar.nested, side)}


def select_side(jars, side):
    selected, excluded = {}, {}
    for mod_id, jar in jars.items():
        if jar.environment not in ("*", side):
            excluded[mod_id] = f"Fabric environment={jar.environment}"
        elif side == "server" and mod_id in CLIENT_GUI:
            reviewed_hash, reason = CLIENT_GUI[mod_id]
            if jar.sha256 != reviewed_hash:
                raise RuntimeError(f"Server side of changed {mod_id} ({jar.sha256}) needs review")
            excluded[mod_id] = reason
        else:
            selected[mod_id] = jar

    # Check provider existence, not version ranges: nested candidates can offer
    # several versions of one ID (e.g. Fabric modules and the printer wrapper).
    # Fabric Loader resolves their compatible versions, conflicts and dependencies
    # when the staged Java processes boot. Never silently omit unknown dependencies.
    known_ids = providers(jars.values())
    while True:
        available = BUILTINS | providers(selected.values(), side)
        missing = {mod_id: set(jar.metadata.get("depends", ())) - available
                   for mod_id, jar in selected.items()}
        missing = {mod_id: deps for mod_id, deps in missing.items() if deps}
        if not missing:
            return selected, excluded
        gone = {mod_id: deps for mod_id, deps in missing.items() if deps <= known_ids}
        if side != "server" or not gone:
            explanations = [f"{mod_id}: {', '.join(sorted(deps))}" for mod_id, deps in sorted(missing.items())]
            raise RuntimeError(f"Unresolved CFS {side} dependencies: {'; '.join(explanations)}")
        for mod_id, deps in gone.items():
            excluded[mod_id] = f"requires unavailable server-side mod(s): {', '.join(sorted(deps))}"
            del selected[mod_id]


def outside_instance(path, source_mods):
    """Do not create a staging/evidence/temp destination in the source instance."""
    if path.resolve().is_relative_to(source_mods.resolve(strict=True).parent):
        raise RuntimeError(f"Destination must be outside the CFS source instance: {path}")


def stage(source, destination, showcase=None, *, require_maid=False):
    """Write fresh side mod directories, dedicated direct-connection settings, and manifest."""
    source = source.resolve(strict=True)
    if not source.is_dir():
        raise RuntimeError(f"Expected the CFS mods directory: {source}")
    outside_instance(destination, source)
    inputs, skipped = {}, []
    for path in sorted(source.iterdir()):
        if path.suffix.lower() != ".jar":
            skipped.append({"filename": path.name, "reason": "not an enabled top-level JAR"})
            continue
        jar = inspect_jar(path)
        if jar.id in SHOWCASE:
            skipped.append({**jar.record(), "reason": "Showcase JARs are supplied explicitly to the harness"})
            continue
        previous = inputs.get(jar.id)
        if previous:
            if previous.sha256 != jar.sha256:
                raise RuntimeError(f"Conflicting CFS JARs for {jar.id}: "
                                   f"{previous.path.name} ({previous.metadata['version']}, {previous.sha256}) and "
                                   f"{jar.path.name} ({jar.metadata['version']}, {jar.sha256})")
            skipped.append({**jar.record(), "reason": f"byte-identical duplicate of {previous.path.name}"})
            continue
        inputs[jar.id] = jar
    selections, excluded = {}, {"both": skipped}
    required = {"fabric-api": API}
    if require_maid:
        required.update({MAID: None, "forgeconfigapiport": None})
    for side in SIDES:
        selections[side], excluded_ids = select_side(inputs, side)
        excluded[side] = [{**inputs[mod_id].record(), "reason": reason}
                          for mod_id, reason in sorted(excluded_ids.items())]
        for mod_id, expected_version in required.items():
            jar = selections[side].get(mod_id)
            if jar is None or (expected_version is not None and jar.metadata["version"] != expected_version):
                raise RuntimeError(f"Expected CFS {mod_id} {expected_version or 'JAR'} on {side}")
        if showcase is not None:
            path = showcase[side].resolve(strict=True)
            jar = inspect_jar(path)
            if jar.id != f"openysm_showcase_{side}" or jar.environment not in ("*", side):
                raise RuntimeError(f"Expected the Showcase {side} distribution, not {path}")
            if path.name in {candidate.path.name for candidate in selections[side].values()}:
                raise RuntimeError(f"CFS {side} filename collides with {path.name}")
            selections[side][jar.id] = jar

    destination.mkdir(parents=True, exist_ok=False)
    files, manifests = {}, {}
    for side in SIDES:
        mods = destination / side / "mods"
        mods.mkdir(parents=True)
        files[side], manifests[side] = {}, []
        for mod_id, jar in sorted(selections[side].items()):
            target = mods / jar.path.name
            shutil.copyfile(jar.path, target)
            if digest(target) != jar.sha256:
                raise RuntimeError(f"CFS mod changed while staging: {jar.path}")
            files[side][mod_id] = target
            manifests[side].append(jar.record())
    configs = {}
    if "zstdnet" in files["server"]:
        # Its default dedicated proxy opens additional listeners and moves the
        # game off its configured port. Preserve the JAR but use direct TCP.
        config = destination / "server" / ZSTD_CONFIG
        config.parent.mkdir()
        config.write_bytes(ZSTD_DIRECT)
        configs[config.relative_to(destination).as_posix()] = digest(config)
    (destination / MANIFEST).write_text(json.dumps({"minecraft": MINECRAFT, "fabric_loader": LOADER,
                                                    "mods": manifests, "excluded": excluded, "config_sha256": configs},
                                                   ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"CFS mods staged: {len(files['client'])} client, {len(files['server'])} server. Manifest: {destination / MANIFEST}",
          flush=True)
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="CFS instance's source mods directory (read-only).")
    parser.add_argument("destination", type=Path, help="New directory outside the CFS instance.")
    parser.add_argument("--mod", type=Path, help="Add this Showcase client distribution instead of the source copy.")
    parser.add_argument("--server-mod", type=Path, help="Add this Showcase dedicated server distribution.")
    parser.add_argument("--require-maid", action="store_true", help="Verify Liequan and its config dependency on both sides.")
    args = parser.parse_args()
    if bool(args.mod) != bool(args.server_mod):
        parser.error("--mod and --server-mod must be supplied together")
    showcase = {"client": args.mod, "server": args.server_mod} if args.mod else None
    stage(args.source, args.destination, showcase, require_maid=args.require_maid)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, OSError) as error:
        sys.exit(f"CFS modpack: {error}")
