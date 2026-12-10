#!/usr/bin/env python3
"""Assemble independent Gradle modules into a universal client and x64 platform servers."""

import argparse
from collections import defaultdict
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
    "server": ("openysm_showcase.server.mixins.json", "openysm_showcase_fabric.server.mixins.json",
               "openysm_showcase_maid.server.mixins.json"),
}
ZSTD_JAR = "META-INF/jars/zstd-jni-1.6.0-1.jar"
ZSTD_DESKTOP = {
    "windows-x64": "win/amd64/libzstd-jni-1.6.0-1.dll",
    "windows-arm64": "win/aarch64/libzstd-jni-1.6.0-1.dll",
    "linux-x64": "linux/amd64/libzstd-jni-1.6.0-1.so",
    "linux-arm64": "linux/aarch64/libzstd-jni-1.6.0-1.so",
    "macos-x64": "darwin/x86_64/libzstd-jni-1.6.0-1.dylib",
    "macos-arm64": "darwin/aarch64/libzstd-jni-1.6.0-1.dylib",
}
ZSTD_ANDROID = {
    f"natives/{ID}/{target}/libzstd-jni-1.6.0-1.so" for target in ("android-arm64", "android-x64")
}
RENDERER_NATIVES = {
    f"natives/{ID}/{target}/{library}" for library, targets in {
        "openysm-showcase-core.dll": ("windows-x64",),
        "libopenysm-showcase-core.so": ("linux-x64", "linux-arm64", "android-x64", "android-arm64"),
        "libopenysm-showcase-core.dylib": ("macos-x64", "macos-arm64"),
    }.items() for target in targets
}
NDK_NOTICE = "META-INF/licenses/Android-NDK-LLVM-NOTICE.txt"
TARGET_KEY = f"{ID}:target"
NATIVE_LIBRARY = re.compile(r"\.(?:dll|dylib|jnilib|so(?:\.\d+)*)$", re.IGNORECASE)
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


def strip_zstd_manifest(data):
    # Drop the OSGi native metadata and its continuation lines; the Java bindings
    # still use the original version and upstream resource names at runtime.
    excluded = {b"bundle-nativecode", b"private-package"}
    lines = []
    drop = False
    for line in data.splitlines():
        if not line.startswith(b" "):
            drop = line.partition(b":")[0].lower() in excluded
        if not drop:
            lines.append(line)
    return b"\r\n".join(lines) + b"\r\n"


def split_zstd(data):
    entries = {}
    natives = {}
    with zipfile.ZipFile(BytesIO(data)) as archive:
        for entry in archive.infolist():
            if entry.is_dir():
                continue
            name = entry.filename
            if name in entries or name in natives:
                raise ValueError(f"Duplicate zstd-jni archive member: {name}")
            content = archive.read(entry)
            if NATIVE_LIBRARY.search(name):
                if not content:
                    raise ValueError(f"Empty zstd-jni binary: {name}")
                natives[name] = content
            else:
                entries[name] = content
    expected = set(ZSTD_DESKTOP.values())
    if natives.keys() != expected:
        raise ValueError(f"Unexpected zstd-jni targets: missing {sorted(expected - natives.keys())}, "
                         f"extra {sorted(natives.keys() - expected)}")
    manifest = "META-INF/MANIFEST.MF"
    entries[manifest] = strip_zstd_manifest(entries[manifest])
    # Distinguish this shared Java-only Fabric candidate from the historical
    # nested zstd-jni JAR. Do not change the JNI ABI or upstream Java classes.
    metadata = json.loads(entries["fabric.mod.json"])
    if metadata["id"] != "com_github_luben_zstd-jni" or metadata["version"] != "1.6.0-1":
        raise ValueError("Unexpected version or identity for bundled zstd-jni")
    metadata["version"] = "1.6.0-1.openysm.1"
    entries["fabric.mod.json"] = json.dumps(metadata, indent=2).encode() + b"\n"
    java = BytesIO()
    write_zip(java, entries)
    return java.getvalue(), natives


def mod_description(base, side, versions, nested, target=None):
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
            if (key.rsplit(":", 1)[1] == "star_models") == (side == "core")]}
    if target is not None:
        result["custom"][TARGET_KEY] = target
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


def module_sources(jdeps, side, archive, source, shared=()):
    files = {}
    for entry in archive.infolist():
        if entry.is_dir() or entry.filename == 'META-INF/MANIFEST.MF':
            continue
        if entry.filename in files:
            raise ValueError(f'Duplicate {side} archive member: {entry.filename}')
        files[entry.filename] = archive.read(entry)
    classes = {class_name(name) for name in files if name.endswith('.class')}
    required = set({'core': CORE_CLASSES, 'client': CLIENT_CLASSES, 'server': SERVER_CLASSES}[side])
    required.update(mixin_classes(archive, side))
    if missing := required - classes:
        raise ValueError(f'Missing {side} classes: {sorted(missing)}')
    if duplicate := classes.intersection(shared):
        raise ValueError(f'Duplicate shared classes in {side}: {sorted(duplicate)}')
    if any(name.split('$', 1)[0] in DEVELOPMENT for name in classes):
        raise ValueError(f'Development bootstrap leaked into {side}')
    for owner, targets in references(jdeps, source).items():
        for target in targets:
            if side != 'client' and target.startswith(('net.minecraft.client.', 'com.mojang.blaze3d.', 'org.lwjgl.')):
                raise ValueError(f'{side} links a client API: {owner} -> {target}')
            if target not in classes and target not in shared and not target.startswith(
                    ('net.minecraft.client.', 'com.mojang.blaze3d.', 'org.lwjgl.')):
                raise ValueError(f'{side} references another module: {owner} -> {target}')
    return files, classes


def assemble(module_paths, descriptor, dependencies, destination, jdeps, versions, core_lock, allow_new_core):
    destination.mkdir(parents=True, exist_ok=True)
    base = json.loads(descriptor.read_text(encoding='utf-8'))
    partitions, classes = {}, {}
    for side, path in module_paths.items():
        with zipfile.ZipFile(path) as archive:
            partitions[side], classes[side] = module_sources(jdeps, side, archive, path, classes.get('core', ()))
    if 'client' in classes and 'server' in classes and classes['client'] & classes['server']:
        raise ValueError('Client and server modules contain duplicate classes')
    codec_path = dependencies / Path(ZSTD_JAR).name
    partitions['core'][ZSTD_JAR], codec_natives = split_zstd(codec_path.read_bytes())
    declared_jars = {ZSTD_JAR}
    for dependency in sorted(dependencies.glob('*.jar')):
        if dependency != codec_path:
            name = 'META-INF/jars/' + dependency.name
            partitions['core'][name] = dependency.read_bytes()
            declared_jars.add(name)
    icon = partitions['core'][base['icon']]
    if 'client' in partitions:
        expected = ZSTD_ANDROID | RENDERER_NATIVES
        actual = {name for name in partitions['client'] if NATIVE_LIBRARY.search(name)}
        if actual != expected or NDK_NOTICE not in partitions['client']:
            raise ValueError('Missing client native resources; run scripts/build-native.sh all')
        if any(not partitions['client'][name] for name in expected | {NDK_NOTICE}):
            raise ValueError('Empty client native resource')
    for side in ('core', 'server'):
        if side in partitions and any(NATIVE_LIBRARY.search(name) for name in partitions[side]):
            raise ValueError(f'{side} module contains a native library')
    core_files = partitions['core']
    core_files['fabric.mod.json'] = mod_description(base, 'core', versions, declared_jars)
    fingerprint = core_content_digest(core_files).hex()
    approved = core_lock.get(versions['core'])
    if (approved is None and not allow_new_core) or (approved is not None and approved != fingerprint):
        raise ValueError(f"Core {versions['core']} lock: expected {approved}; generated {fingerprint}")
    print(f"Core {versions['core']}: member SHA-256 {fingerprint}")
    core = BytesIO()
    write_zip(core, core_files)
    core_path = f"META-INF/jars/openysm-showcase-core-{versions['core']}.jar"
    targets = [("client", None, codec_natives)] if 'client' in partitions else []
    if 'server' in partitions:
        targets += [('server', target, {path: codec_natives[path]})
                    for target, path in ZSTD_DESKTOP.items() if target.endswith('-x64')]
    for side, target, natives in targets:
        files = partitions[side] | natives | {core_path: core.getvalue(), base['icon']: icon}
        files['fabric.mod.json'] = mod_description(base, side, versions, (core_path,), target)
        suffix = f'-{target}' if target else ''
        output = destination / f'openysm-showcase-{side}-fabric-{versions[side]}{suffix}.jar'
        write_zip(output, files)
        print(f"{output.name}: {len(classes[side])} side classes, {len(classes['core'])} shared classes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--core-module', type=Path, required=True)
    parser.add_argument('--client-module', type=Path)
    parser.add_argument('--server-module', type=Path)
    parser.add_argument('--descriptor', type=Path, required=True)
    parser.add_argument('--dependencies', type=Path, required=True)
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
    modules = {name: path for name in SIDES if (path := getattr(args, f'{name}_module')) is not None}
    if len(modules) < 2:
        parser.error('Provide at least one distribution module')
    assemble(modules, args.descriptor, args.dependencies, args.output, args.jdeps, versions,
             json.loads(args.core_lock.read_text(encoding='utf-8')), args.allow_new_core)
