#!/usr/bin/env python3
"""Partition Loom output into two Fabric packages and an identical nested runtime."""

import argparse
from collections import defaultdict, deque
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
import subprocess
import zipfile

PREFIX = "org.openysm.showcase."
ID = "openysm_showcase"
SIDES = ("core", "client", "server")
MOD_IDS = {side: f"{ID}_{side}" for side in SIDES}
CORE_CLASSES = ("fabric.ShowcaseFabricCore", "fabric.ShowcaseFabricIds", "fabric.YsmComponents")
CLIENT_CLASSES = ("fabric.client.ShowcaseFabricClientMain", "fabric.client.OpenYsmShowcaseFabricClient")
SERVER_CLASSES = ("fabric.ShowcaseFabricServer", "fabric.YsmServerComponents", "config.ServerConfig",
                  "model.ServerModelManager", "capability.ModelInfoCapability", "event.CommandRegistry",
                  "network.message.ServerDirectoryPackets", "internal.api.network.fabric.YSMChannelServerImpl")
CLIENT_PREFIXES = ("client.", "publication.client.", "fabric.client.", "internal.gui.")
CLIENT_ONLY_CLASSES = {"NativeLibLoader", "config.GeneralConfig", "publication.EncryptedLookCache", "publication.EncryptedLookCacheRecords",
                       "publication.LookCacheOwners", "publication.ShowcaseModelMemoryPolicy"}
DEVELOPMENT = {"fabric.OpenYsmShowcaseFabric", "event.YsmEventBootstrap"}
MIXINS = {
    "core": ("openysm_showcase.core.mixins.json",),
    "client": ("openysm_showcase.client.mixins.json", "openysm_showcase_fabric.client.mixins.json",
               "openysm_showcase_maid.mixins.json"),
    "server": ("openysm_showcase.server.mixins.json", "openysm_showcase_fabric.server.mixins.json"),
}
CLIENT_NATIVE = re.compile(r"(?:^|/)libopenysm-showcase-core\.(?:so|dylib)$|(?:^|/)openysm-showcase-core\.dll$")
SEMVER = re.compile(r"(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?")


def class_name(path):
    return path.removesuffix(".class").replace("/", ".").removeprefix(PREFIX)


def metadata(archive, name):
    return json.loads(archive.read(name))


def mixin_classes(archive, side):
    roots = []
    for path in MIXINS[side]:
        data = metadata(archive, path)
        package = data["package"].removeprefix(PREFIX)
        roots.extend(f"{package}.{name}" for section in ("mixins", "client", "server")
                     for name in data.get(section, []))
        if data.get("plugin"):
            roots.append(data["plugin"].removeprefix(PREFIX))
    return roots


def references(jdeps, source):
    result = subprocess.run([jdeps, "--multi-release", "25", "-verbose:class", "-filter:none", str(source)],
                            text=True, check=True, stdout=subprocess.PIPE)
    graph = defaultdict(set)
    for line in result.stdout.splitlines():
        match = re.match(r"\s+(\S+)\s+->\s+(\S+)", line)
        if match and match[1].startswith(PREFIX):
            target = match[2]
            if target.startswith((PREFIX, "net.minecraft.client.", "com.mojang.blaze3d.", "org.lwjgl.")):
                graph[match[1].removeprefix(PREFIX)].add(target.removeprefix(PREFIX))
    return graph


def closure(classes, graph, roots, side):
    selected = set()
    parents = {root: None for root in roots}
    pending = deque(sorted(parents))
    while pending:
        name = pending.popleft()
        if name not in classes:
            chain = [name]
            while parents[chain[-1]] is not None:
                chain.append(parents[chain[-1]])
            raise ValueError(f"{side} reaches unavailable class: {' -> '.join(reversed(chain))}")
        selected.add(name)
        relatives = classes[name.split("$", 1)[0]]
        for target in sorted(graph[name] | relatives):
            if target not in parents and (side == "server" or not target.startswith(
                    ("net.minecraft.client.", "com.mojang.blaze3d.", "org.lwjgl."))):
                parents[target] = name
                pending.append(target)
    return selected


def class_partition(source, archive, jdeps):
    classes = defaultdict(set)
    for item in archive.namelist():
        if item.startswith(PREFIX.replace(".", "/")) and item.endswith(".class"):
            name = class_name(item)
            outer = name.split("$", 1)[0]
            if outer not in DEVELOPMENT:
                classes[outer].add(name)
                classes[name].add(name)
    graph = references(jdeps, source)
    common = set(CORE_CLASSES) | set(mixin_classes(archive, "core"))
    server_only = set(SERVER_CLASSES) | set(mixin_classes(archive, "server"))
    server_only |= {name for name in classes if name.startswith("publication.server.")}
    server = closure(classes, graph, common | server_only, "server")
    client_required = set(CLIENT_CLASSES) | set(mixin_classes(archive, "client"))
    client = closure(classes, graph, common | client_required | (set(classes) - server), "client")
    overlap = client & server_only
    if overlap:
        raise ValueError(f"Client distribution reaches server-only roots: {', '.join(sorted(overlap))}")
    server_client_classes = (server & client_required) | {
        name for name in server if name.startswith(CLIENT_PREFIXES) or name.split("$", 1)[0] in CLIENT_ONLY_CLASSES
    }
    if server_client_classes:
        raise ValueError(f"Server distribution reaches client-only classes: {', '.join(sorted(server_client_classes))}")
    core = client & server
    return {"core": core, "client": client - core, "server": server - core}


def write_zip(stream, entries):
    with zipfile.ZipFile(stream, "w", zipfile.ZIP_DEFLATED, compresslevel=8) as output:
        for path, data in sorted(entries.items()):
            info = zipfile.ZipInfo(path, (1980, 1, 1, 0, 0, 0))
            # Dependencies and the core are already compressed JARs. Re-deflating them in each
            # archive saves little space and makes both the build and nesting do extra work.
            info.compress_type = (zipfile.ZIP_STORED if path.startswith("META-INF/jars/") and path.endswith(".jar")
                                  else zipfile.ZIP_DEFLATED)
            info.external_attr = 0o644 << 16
            output.writestr(info, data, compresslevel=8)


def mod_description(base, side, versions, nested):
    entrypoints = {
        "core": {"cardinal-components-entity": [PREFIX + "fabric.YsmComponents"]},
        "client": {"main": [PREFIX + CLIENT_CLASSES[0]], "client": [PREFIX + CLIENT_CLASSES[1]]},
        "server": {"main": [PREFIX + SERVER_CLASSES[0]],
                   "cardinal-components-entity": [PREFIX + SERVER_CLASSES[1]]},
    }
    result = {key: base[key] for key in ("schemaVersion", "authors", "contact", "license", "icon")}
    result.update(id=MOD_IDS[side], version=versions[side], name=f"OpenYSM Showcase {side.title()}",
                  description={"core": "Embedded runtime shared by the client and server packages.",
                               "client": "Local model rendering and multiplayer appearances.",
                               "server": "Serves model catalogs and public appearances on dedicated and LAN hosts."}[side],
                  environment="client" if side == "client" else "*", entrypoints=entrypoints[side],
                  mixins=list(MIXINS[side]), jars=[{"file": name} for name in sorted(nested)],
                  breaks={**base["breaks"], ID: "*"})
    if side == "core":
        result["depends"] = base["depends"]
    else:
        result["depends"] = {MOD_IDS["core"]: f"={versions['core']}"}
    if side != "client":
        result["custom"] = {"cardinal-components": [
            key for key in base["custom"]["cardinal-components"]
            if (key.rsplit(":", 1)[1] in ("star_models", "auth_models")) == (side == "core")]}
    return json.dumps(result, indent=2, ensure_ascii=False).encode() + b"\n"


def core_content_digest(members):
    """Fingerprint runtime members, independent of ZIP container headers and compression."""
    digest = sha256(b"OpenYSM core members v1\0")
    for name, data in sorted(members.items()):
        key = name.encode()
        digest.update(len(key).to_bytes(4, "big"))
        digest.update(key)
        if name.startswith("META-INF/jars/") and name.endswith(".jar"):
            with zipfile.ZipFile(BytesIO(data)) as nested:
                files = [entry for entry in nested.infolist() if not entry.is_dir()]
                if len({entry.filename for entry in files}) != len(files):
                    raise ValueError(f"Duplicate archive names in embedded dependency: {name}")
                digest.update(core_content_digest({entry.filename: nested.read(entry) for entry in files}))
        else:
            digest.update(sha256(data).digest())
    return digest.digest()


def partition(source, destination, jdeps, versions, core_lock=None, allow_new_core=False):
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(source) as archive:
        base = metadata(archive, "fabric.mod.json")
        assert base["id"] == ID
        by_class = class_partition(source, archive, jdeps)
        owner = {name: side for side, names in by_class.items() for name in names}
        partitions = {side: {} for side in SIDES}
        all_mixins = {name: side for side, entries in MIXINS.items() for name in entries}
        assert len(all_mixins) == sum(map(len, MIXINS.values()))
        declared_jars = {entry["file"] for entry in base["jars"]}
        for entry in archive.infolist():
            path = entry.filename
            if entry.is_dir() or path in ("fabric.mod.json", "META-INF/MANIFEST.MF"):
                continue
            if path.endswith(".class"):
                side = owner.get(class_name(path))
                if side is None:
                    assert class_name(path).split("$", 1)[0] in DEVELOPMENT, path
                    continue
            elif path in all_mixins:
                side = all_mixins[path]
            elif path == "META-INF/openysm-showcase/builtin-default.json":
                side = "server"
            elif path.startswith(f"assets/{ID}/builtin/default/"):
                side = "client"
            elif path.startswith(("META-INF/licenses/", "data/", f"assets/{ID}/builtin/")) or path in declared_jars:
                side = "core"
            elif path.startswith(("assets/", "natives/")):
                side = "client" if not path.rsplit("/", 1)[1].startswith("libzstd-jni-") else "core"
            elif path == base["icon"]:
                for side in SIDES:
                    partitions[side][path] = archive.read(entry)
                continue
            else:
                raise ValueError(f"Resource has no distribution owner: {path}")
            partitions[side][path] = archive.read(entry)
    assert all(not CLIENT_NATIVE.search(path) for side in ("core", "server") for path in partitions[side]), "Server includes renderer JNI"
    core = BytesIO()
    partitions["core"]["fabric.mod.json"] = mod_description(base, "core", versions, declared_jars)
    if core_lock is not None:
        fingerprint = core_content_digest(partitions["core"]).hex()
        approved = core_lock.get(versions['core'])
        if approved is None and not allow_new_core:
            raise ValueError(f"Unregistered core version {versions['core']}; review candidate digest {fingerprint}")
        if approved is not None and approved != fingerprint:
            raise ValueError(f"Core {versions['core']} is locked to {approved}; current digest is {fingerprint}. "
                             "Use a new core version for changed runtime contents.")
        print(f"Core {versions['core']}: member SHA-256 {fingerprint}")
    write_zip(core, partitions["core"])
    core_path = f"META-INF/jars/openysm-showcase-core-{versions['core']}.jar"
    for side in ("client", "server"):
        files = partitions[side]
        files[core_path] = core.getvalue()
        files["fabric.mod.json"] = mod_description(base, side, versions, (core_path,))
        target = destination / f"openysm-showcase-{side}-fabric-{versions[side]}.jar"
        write_zip(target, files)
        print(f"{target.name}: {len(by_class[side])} side classes, {len(by_class['core'])} shared classes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--jdeps", required=True)
    parser.add_argument("--core-lock", type=Path, required=True)
    parser.add_argument("--allow-new-core", action="store_true", help="Build a new core version before registering its reviewed digest")
    for name in SIDES:
        parser.add_argument(f"--{name}-version", required=True)
    args = parser.parse_args()
    versions = {name: getattr(args, f"{name}_version") for name in SIDES}
    if not all(map(SEMVER.fullmatch, versions.values())):
        parser.error("All distribution and embedded-runtime versions must be explicit SemVer values")
    partition(args.input, args.output, args.jdeps, versions, json.loads(args.core_lock.read_text(encoding="utf-8")),
              args.allow_new_core)
