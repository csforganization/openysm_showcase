#!/usr/bin/env python3
"""Run supplied OpenYSM jar on cached Fabric 26.2 with isolated TCP clients."""

import argparse
from contextlib import ExitStack
import fcntl
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile


ROOT = Path(__file__).resolve().parents[2]
SOURCES = ROOT / "src/showcaseTest"
MC = "26.2"
LOADER = "0.19.5"
API = "0.161.1+26.2"
GAMETEST = "4.0.23+4a7fa0819e"
MINIMUM_FABRIC = ("0.19.3", "0.154.0+26.2", "4.0.21+4a7fa0819e")
ROLES = ("Publisher", "ViewerA", "ViewerB")
STRESS_PUBLISHERS = ("Publisher", "LoadA", "LoadB", "LoadC")
DEFAULT_MOD = ROOT / "build/libs/openysm-showcase-fabric-1.2.0-dev.33+mc26.2.jar"


def artifact(cache, coordinate, filename=None):
    group, name, version, *classifier = coordinate.split(":")
    suffix = "-" + classifier[0] if classifier else ""
    filename = filename or f"{name}-{version}{suffix}.jar"
    choices = sorted((cache / group / name / version).glob(f"*/{filename}"))
    if not choices:
        raise RuntimeError(f"Missing cached artifact {coordinate} ({filename}) in {cache}")
    return choices[0]


def linux_library(library):
    if "rules" not in library:
        return True
    machine = platform.machine()
    arch = {"x86_64": "x86_64", "aarch64": "arm64"}.get(machine, machine)
    allowed = False
    for rule in library["rules"]:
        system = rule.get("os", {})
        if rule.get("features") or system.get("name", "linux") != "linux":
            continue
        if "arch" in system and system["arch"] not in (arch, machine):
            continue
        if "version" in system:
            raise RuntimeError(f"Unsupported launcher OS rule {rule}")
        allowed = rule["action"] == "allow"
    return allowed


def write_if_matches(archive, entry, target, sha256):
    data = archive.read(entry)
    if hashlib.sha256(data).hexdigest() != sha256:
        raise RuntimeError(f"Invalid server bundle entry {entry}")
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)


def launch_inputs(home, work, versions=(LOADER, API, GAMETEST), api_override=None):
    loader_version, api_version, gametest_version = versions
    loom = home / "caches/fabric-loom"
    cache = home / "caches/modules-2/files-2.1"
    minecraft = loom / MC
    version = json.loads((minecraft / "mojang_minecraft_info.json").read_text())
    loader = artifact(cache, f"net.fabricmc:fabric-loader:{loader_version}")
    api = api_override if api_override is not None else artifact(cache, f"net.fabricmc.fabric-api:fabric-api:{api_version}")
    gametest = artifact(cache, f"net.fabricmc.fabric-api:fabric-gametest-api-v1:{gametest_version}")
    with zipfile.ZipFile(loader) as archive:
        fabric = json.loads(archive.read("fabric-installer.json"))
    libraries = fabric["libraries"]
    common = [loader, *(artifact(cache, lib["name"]) for lib in libraries["common"])]
    client = [minecraft / "minecraft-client.jar", *common]
    for lib in version["libraries"]:
        if linux_library(lib):
            filename = Path(lib["downloads"]["artifact"]["path"]).name
            client.append(artifact(cache, lib["name"], filename))
    server = list(common)
    with zipfile.ZipFile(minecraft / "minecraft-server.jar") as archive:
        for folder in ("versions", "libraries"):
            for row in archive.read(f"META-INF/{folder}.list").decode().splitlines():
                digest, _, name = row.split("\t")
                target = work / "server-runtime" / folder / name
                write_if_matches(archive, f"META-INF/{folder}/{name}", target, digest)
                server.append(target)
    client_natives = work / "client-natives"
    client_natives.mkdir()
    for jar in client:
        if "-natives-linux" in jar.name:
            with zipfile.ZipFile(jar) as archive:
                for entry in archive.namelist():
                    name = Path(entry).name
                    if name.endswith(".so"):
                        (client_natives / name).write_bytes(archive.read(entry))
    asset_index = f'{MC}-{version["assetIndex"]["id"]}'
    assets = loom / "assets"
    if not (assets / "indexes" / f"{asset_index}.json").is_file():
        raise RuntimeError(f"Missing cached assets index {asset_index} in {assets}")
    return client, server, api, gametest, client_natives, assets, asset_index, fabric["mainClass"]


def classpath(paths):
    return os.pathsep.join(str(path) for path in paths)


def build_fixture(javac, work, client, mod, api, gametest, mode, maid_mods=(), compile_sides=(), requirements=None,
                  regular_dedicated=False, maid_storage_probe=False, free_camera_smoke=False, carpet=False,
                  carpet_disconnect=False, remote_pose=False):
    api_jars = []
    with zipfile.ZipFile(api) as archive:
        for entry in archive.namelist():
            if entry.startswith("META-INF/jars/") and entry.endswith(".jar"):
                target = work / "compile-api" / Path(entry).name
                target.parent.mkdir(exist_ok=True)
                target.write_bytes(archive.read(entry))
                api_jars.append(target)
    classes = work / f"fixture-classes-{mode}"
    source = SOURCES / "oldPeer" if mode == "old-peer" else SOURCES
    files = sorted((source / "java").rglob("*.java"))
    if mode == "unmodded":
        files = [file for file in files if file.name in ("Signals.java", "UnmoddedProbe.java", "ShowcaseTrafficMixin.java")]
    elif mode == "maid-server":
        names = {"Signals.java", "ShowcaseGameTest.java", "CfsResurrectionFixture.java", "CfsMaidStorageFixture.java"}
        if maid_storage_probe:
            names.update(("MaidRegionProofMixin.java", "MaidRegionReadMixin.java"))
        files = [file for file in files if file.name in names]
    elif mode == "restart-looks":
        files = [file for file in files if file.name in ("Signals.java", "SavedLookProbe.java", "WireTap.java",
                                                         "ConnectionMixin.java", "WorldAppearanceObservationMixin.java",
                                                         "ShowcaseTrafficMixin.java", "PackObservationMixin.java")]
    elif mode == "first-person":
        files = [file for file in files if file.name.startswith("FirstPerson") or file.name == "Signals.java"]
    elif mode == "crowd-bench":
        names = {"ShowcaseGameTest.java", "CfsResurrectionFixture.java", "CfsMaidStorageFixture.java",
                 "FixtureClient.java", "Signals.java"}
        files = [file for file in files if file.name in names or file.name.startswith(("CrowdBench", "CrowdCold", "CrowdPolicy"))]
    else:
        files = [file for file in files if not file.name.startswith(("SavedLookProbe", "Unmodded", "FirstPerson", "CrowdBench", "CrowdCold", "CrowdPolicy"))
                 and (mode == "handshake" or file.name != "ShowcaseTrafficMixin.java")
                 and (mode == "maid" or not file.name.startswith("Maid")
                      or carpet and file.name in ("MaidPickingInvoker.java", "MaidKeyboardInvoker.java"))
                 and (carpet or not file.name.startswith("Carpet"))
                 and (carpet_disconnect or file.name != "CarpetDisconnectMixin.java")
                 and (mode == "lod-player" or not file.name.startswith("LodPlayer"))
                 and (remote_pose or not file.name.startswith("RemotePose"))
                 and (free_camera_smoke or not file.name.startswith("FreeCamera"))]
    if mode == "old-peer":
        files.append(next((SOURCES / "java").rglob("Signals.java")))
    elif mode == "release-smoke":
        files = [file for file in files if file.name in ("ReleaseProbeClient.java", "Signals.java")
                 or file.name.startswith(("FreeCamera", "Carpet", "Maid", "RemotePose"))]
    elif mode in ("smoke", "handshake"):
        names = {"ShowcaseGameTest.java", "CfsResurrectionFixture.java", "CfsMaidStorageFixture.java",
                 "FixtureClient.java", "Signals.java", "GameTestServerMixin.java"}
        if mode == "handshake":
            names.update(("HandshakeFixtureClient.java", "WireTap.java", "ConnectionMixin.java", "ShowcaseTrafficMixin.java"))
        files = [file for file in files if file.name in names]
    result = subprocess.run([javac, "-proc:none", "--release", "25", "-encoding", "UTF-8",
                             "-classpath", classpath([*client, mod, *compile_sides, gametest, *api_jars, *maid_mods]),
                             "-d", str(classes), *(str(path) for path in files)], cwd=work)
    if result.returncode:
        raise RuntimeError(f"Fixture javac exited with code {result.returncode}")
    fixture = work / f"showcase-test-{mode}.jar"
    metadata = json.loads((source / "resources/fabric.mod.json").read_text())
    if requirements is not None:
        for mod_id in ("openysm_showcase", "openysm_showcase_client", "openysm_showcase_server", "openysm_showcase_core"):
            metadata["depends"].pop(mod_id, None)
        metadata["depends"].update({mod_id: "*" for mod_id in requirements})
    mixin_name, = metadata["mixins"]
    mixins = json.loads((source / "resources" / mixin_name).read_text())
    if regular_dedicated:
        metadata["entrypoints"]["server"] = metadata["entrypoints"].pop("fabric-gametest")
        mixins.pop("server")  # The normal dedicated player limit is set in server.properties.
        if maid_storage_probe:
            mixins["server"] = ["MaidRegionProofMixin", "MaidRegionReadMixin"]
    if mode == "maid-server":
        metadata["environment"] = "server"
        metadata["entrypoints"].pop("client")
        mixins.pop("client")
        if not maid_storage_probe:
            metadata.pop("mixins")
    if mode == "release-smoke":
        metadata["environment"] = "client"
        metadata["entrypoints"] = {"client": ["org.openysm.showcase.publication.test.ReleaseProbeClient"]}
        if carpet:
            metadata["entrypoints"]["client"].append("org.openysm.showcase.publication.test.CarpetProbe")
            mixins.pop("mixins", None)
            mixins.pop("server", None)
            mixins["client"] = ["MaidKeyboardInvoker", "MaidPickingInvoker", "CarpetDrawProbe"]
            if carpet_disconnect:
                metadata["environment"] = "*"
                mixins["server"] = ["CarpetDisconnectMixin"]
        elif remote_pose:
            metadata["entrypoints"]["client"].append("org.openysm.showcase.publication.test.RemotePoseClient")
            mixins.pop("server", None)
            mixins["client"] = ["RemotePoseDrawProbe", "RemotePosePacketProbe"]
        elif free_camera_smoke:
            metadata["entrypoints"]["client"].append("org.openysm.showcase.publication.test.FreeCameraProbe")
            mixins.pop("mixins", None)
            mixins.pop("server", None)
            mixins["client"] = ["FreeCameraRenderProbe"]
        else:
            metadata.pop("mixins")
    if mode == "first-person":
        metadata["environment"] = "client"
        metadata["entrypoints"] = {"client": ["org.openysm.showcase.publication.test.FirstPersonProbe"]}
        mixins.pop("server", None)
        mixins["client"] = ["FirstPersonHandProbe", "FirstPersonMeshProbe", "FirstPersonVanillaProbe", "FirstPersonClockProbe"]
    if mode == "unmodded":
        metadata["environment"] = "client"
        metadata["entrypoints"] = {"client": ["org.openysm.showcase.publication.test.UnmoddedProbe"]}
        mixins.pop("server", None)
        mixins["client"] = ["ShowcaseTrafficMixin"]
    if mode == "restart-looks":
        metadata["environment"] = "client"
        metadata["entrypoints"] = {"client": ["org.openysm.showcase.publication.test.SavedLookProbe"]}
        mixins.pop("server", None)
        mixins["client"] = ["ConnectionMixin", "WorldAppearanceObservationMixin", "ShowcaseTrafficMixin", "PackObservationMixin"]
    if mode == "lan-split":
        metadata["entrypoints"] = {"client": ["org.openysm.showcase.publication.test.LanSplitFixture"]}
        mixins.pop("mixins", None)
        mixins["client"] = ["WorldAppearanceObservationMixin"]
    if mode == "smoke":
        del mixins["client"]
        metadata["entrypoints"]["client"].pop()
    if mode == "crowd-bench":
        metadata["entrypoints"]["client"].pop()
        mixins["client"] = ["CrowdBenchFrameMixin", "CrowdBenchMaidMixin", "CrowdBenchPoseMixin",
                             "CrowdBenchAnimationTimeMixin", "CrowdBenchBackendMixin", "CrowdBenchWarmMixin",
                             "CrowdColdTextureMixin", "CrowdColdNativeCacheMixin", "CrowdColdDirectoryInstallMixin"]
    if mode == "lod-player":
        mixins["client"].extend(("LodPlayerFrameMixin", "LodPlayerRendererMixin", "LodPlayerAnimationMixin", "LodPlayerMeshMixin"))
    if mode == "handshake":
        mixins["client"].append("ShowcaseTrafficMixin")
        metadata["entrypoints"]["client"][-1] = "org.openysm.showcase.publication.test.HandshakeFixtureClient"
    if mode == "maid":
        metadata["entrypoints"]["client"][-1] = "org.openysm.showcase.publication.test.MaidFixtureClient"
        mixins["client"].extend(("ArrowCutoverMixin", "MaidShowcaseDrawMixin", "MaidNativeDrawMixin", "MaidPacketObservationMixin",
                                 "MaidKeyboardInvoker", "MaidPickingInvoker", "MaidPickerObservationMixin",
                                 "PackObservationMixin", "AudioObservationMixin"))
    if mode in ("actions", "experience", "restart-policy", "lod-player"):
        mixins["client"].append("ModelMenuTooltipAccessor")
    if mode == "actions":
        mixins["client"].extend(("ActionSeekMixin", "AnimationObservationMixin", "AudioObservationMixin"))
    if mode == "model-motion":
        mixins["client"].append("AnimationObservationMixin")
    if mode == "experience":
        mixins["client"].extend(("PackObservationMixin", "WorldAppearanceObservationMixin", "VanillaAppearanceObservationMixin", "FixtureSkinMixin",
                                 "CartCutoverMixin", "ArrowCutoverMixin", "RenderStateExtractionMixin",
                                 "WingOutlineMixin", "ShoulderOutlineMixin"))
    if mode in ("experience", "restart-policy"):
        mixins["client"].append("AdminPreviewObservationMixin")
    with zipfile.ZipFile(fixture, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("fabric.mod.json", json.dumps(metadata))
        if "mixins" in metadata:
            archive.writestr(mixin_name, json.dumps(mixins))
        for path in sorted(classes.rglob("*.class")):
            archive.write(path, path.relative_to(classes))
    return fixture


def available_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def sanitized_env():
    env = os.environ.copy()
    for name in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH",
                 "XAUTHORITY", "OPENYSM_SHOWCASE_CORE_LIB", "XDG_RUNTIME_DIR", "XDG_CONFIG_HOME",
                 "XDG_CACHE_HOME", "XDG_DATA_HOME", "XDG_STATE_HOME", "DBUS_SESSION_BUS_ADDRESS"):
        env.pop(name, None)
    env["LIBGL_ALWAYS_SOFTWARE"] = "1"
    env["ALSOFT_DRIVERS"] = "null"
    return env


def saved_on_shutdown(log):
    """Minecraft can exit zero after a crash and also logs completed saves during startup."""
    if any(message in log for message in ("Exception in server tick loop", "Encountered an unexpected exception",
                                          "Exception stopping the server")):
        return False
    _, stopped, shutdown = log.rpartition("[Server thread/INFO]: Stopping server")
    return bool(stopped) and "All dimensions are saved" in shutdown


def modded_atlas_ready(log):
    """Require Inventory Particles to finish actual modded item work before the client disconnects."""
    for failure in ("[Inventory Particles/Client]: Failed to execute task",
                    "Failed to link particle configs for MODDED items",
                    "Canceled linking particle configs for MODDED items",
                    "PreparedFrame already in use"):
        if failure in log:
            raise RuntimeError(f"Modded item atlas failure: {failure}")
    # The vanilla and modded phases use the same progress messages. Only count work in the latter.
    _, started, progress = log.rpartition("Started linking particle configs for MODDED items")
    images, finished, _ = progress.partition("Finished linking particle configs for MODDED items!")
    return bool(started and finished and "[Inventory Particles/Client]: Batching item images" in images)


def terminate(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=8)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def reserve_runner(stack, limited):
    # A capped test must not overlap another command from the same checkout.
    # Lock the existing script directory and leave no persistent lock file.
    descriptor = os.open(Path(__file__).resolve().parent, os.O_DIRECTORY | os.O_RDONLY)
    stack.callback(os.close, descriptor)
    try:
        fcntl.flock(descriptor, fcntl.LOCK_NB | (fcntl.LOCK_EX if limited else fcntl.LOCK_SH))
    except BlockingIOError as error:
        raise RuntimeError("A capped run cannot overlap another Showcase run in this checkout") from error


def start(stack, command, directory, log, env, **kwargs):
    cap = 1 if env.get("OPENYSM_TEST_SERIAL") == "1" else 2 if env.get("OPENYSM_TEST_PAIR") == "1" else 0
    limited_client = cap and "--username" in command
    if limited_client:
        active = [p for p in getattr(stack, "_showcase_clients", ()) if p.poll() is None]
        if len(active) >= cap:
            ordinal = "second" if cap == 1 else "third"
            raise RuntimeError(f"Refusing a {ordinal} game client. The active limit is {cap}.")
        options = directory / "options.txt"
        text = options.read_text() if options.exists() else ""
        lines = [line for line in text.splitlines() if not line.startswith("maxFps:")]
        options.write_text("\n".join([*lines, "maxFps:10", ""]))
    output = stack.enter_context(log.open("wb"))
    kwargs.setdefault("stdin", subprocess.DEVNULL)
    process = subprocess.Popen(command, cwd=directory, stdout=output, stderr=subprocess.STDOUT,
                               env=env, **kwargs)
    stack.callback(terminate, process)
    if limited_client:
        stack._showcase_clients = [*active, process]
    return process


def wait_for(description, condition, watch, timeout):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        for name, process in watch:
            if process.poll() is not None:
                raise RuntimeError(f"{name} exited with code {process.returncode} while waiting for {description}")
        if condition():
            return
        time.sleep(0.15)
    raise RuntimeError(f"Timed out waiting for {description}")


def marker(directory, name, value=""):
    temporary = directory / f"{name}.tmp"
    temporary.write_text(value)
    temporary.replace(directory / name)


def start_display(stack, executable, work, env):
    for attempt in range(3):
        number = 200 + secrets.randbelow(8000)
        address = f"/tmp/.X11-unix/X{number}"
        # The network namespace isolates abstract sockets, but Xvfb's lock files are shared.
        if os.path.lexists(address) or os.path.lexists(f"/tmp/.X{number}-lock"):
            continue
        name = f":{number}"
        display = start(stack, [executable, name, "-screen", "0", "800x600x24", "-nolisten", "tcp", "-noreset"],
                        work, work / f"xvfb-{attempt}.log", env)

        def ready():
            for endpoint in ("\0" + address, address):
                with socket.socket(socket.AF_UNIX) as session:
                    try:
                        session.settimeout(0.15)
                        session.connect(endpoint)
                        return True
                    except OSError:
                        pass
            return False

        try:
            wait_for("the isolated Xvfb socket", ready, [("Xvfb", display)], 10)
            return name
        except RuntimeError:
            terminate(display)
    raise RuntimeError("Could not start an isolated Xvfb display")


def setup_instance(directory, mods, config=None):
    directory.mkdir()
    (directory / "home").mkdir()
    target = directory / "mods"
    target.mkdir()
    for mod in mods:
        (target / mod.name).symlink_to(mod)
    if config is not None and config.is_dir():
        shutil.copytree(config, directory / "config")
    # Announcement IDs are independent of the installed mod version. A fresh
    # client shows both generations before it processes quick-play arguments.
    if any(mod.name.startswith("openysm-showcase-client-") for mod in mods) and any(
            mod.name.endswith(("InventoryParticles-5.0.0+26.2+fabric.jar",
                               "InventoryParticles-5.1.0+26.2+fabric.jar")) for mod in mods):
        receipt = directory / "config/mossylib.json5"
        receipt.parent.mkdir(exist_ok=True)
        with receipt.open("x", encoding="utf-8") as output:
            json.dump({"seen_announcements": ["inventory_particles:4.0.0/cache_regeneration",
                                              "inventory_particles:4.0.0/particles_editor",
                                              "inventory_particles:5.0.0/particles_editor"]}, output)


def copy_historical_jar(source, work):
    source = source.resolve(strict=True)
    old = work / ("old-input-" + source.name)
    shutil.copyfile(source, old)
    with zipfile.ZipFile(old) as archive:
        metadata = json.loads(archive.read("fabric.mod.json"))
    if metadata.get("id") != "yes_steve_model":
        raise RuntimeError("Historical JAR must have Fabric mod ID yes_steve_model")
    print(f"Historical OpenYSM SHA-256: {hashlib.sha256(old.read_bytes()).hexdigest()}", flush=True)
    return old


def copy_maid_mods(source, dependency, work):
    source = source.resolve(strict=True)
    if dependency is None:
        candidates = sorted(source.parent.glob("ForgeConfigAPIPort*-Fabric.jar"))
        if len(candidates) != 1:
            raise RuntimeError("Supply --maid-config-api PATH for Liequan's required Forge Config API Port JAR")
        dependency = candidates[0]
    mods = []
    for path, mod_id in ((source, "touhoulittlemaid-liequan"), (dependency, "forgeconfigapiport")):
        path = path.resolve(strict=True)
        with zipfile.ZipFile(path) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata.get("id") != mod_id:
            raise RuntimeError(f"Unexpected mod ID in {path}")
        target = work / path.name
        shutil.copyfile(path, target)
        print(f"{mod_id} {metadata['version']} SHA-256: {hashlib.sha256(target.read_bytes()).hexdigest()}", flush=True)
        mods.append(target)
    return mods


def run_coinstall(args, work, java_options, env, server, server_main, api, mod):
    old = copy_historical_jar(args.coinstall, work)
    instance = work / "coinstall"
    setup_instance(instance, [mod, old, api])
    log = work / "coinstall.log"
    with log.open("wb") as output:
        result = subprocess.run([*java_options, f"-Duser.home={instance / 'home'}",
                                 f"-Djava.io.tmpdir={instance}", "-cp", classpath(server), server_main, "nogui"],
                                cwd=instance, env=env, stdin=subprocess.DEVNULL, stdout=output,
                                stderr=subprocess.STDOUT, timeout=args.timeout)
    report = log.read_text(errors="replace").lower()
    if (result.returncode == 0 or "incompatible mods found" not in report
            or "openysm_showcase" not in report or "yes_steve_model" not in report
            or "incompatible with" not in report or (instance / "config/openysm_showcase").exists()):
        raise RuntimeError(f"Expected Fabric to reject co-installation due to the declared mod conflict; see {log}")
    print(f"Fabric Loader rejected co-installation before standalone initialization. Log: {log}", flush=True)


def scenario_roles(args):
    if args.crowd_bench or args.single_client and args.appearance_handshake:
        return ("ViewerA",)
    if args.lod_player_smoke or args.two_clients and args.appearance_handshake:
        return ("Publisher", "ViewerA")
    if args.stress_rounds:
        return (*ROLES, *STRESS_PUBLISHERS[1:])
    return ROLES


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    probe = ROOT / ".upstream-probe"
    default_home = probe / "gradle-home"
    if not default_home.is_dir():
        default_home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    parser.add_argument("--gradle-home", type=Path, default=default_home)
    parser.add_argument("--mod", type=Path, default=DEFAULT_MOD)
    parser.add_argument("--server-mod", type=Path, help="Use a different packaged OpenYSM jar on the dedicated server.")
    parser.add_argument("--jdk", type=Path, help="JDK 25 home. Defaults to JAVA_HOME or the Java on PATH.")
    parser.add_argument("--xvfb", default=shutil.which("Xvfb") or str(probe / "test-display/root/usr/bin/Xvfb"))
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--bind-smoke", action="store_true", help="Only verify three real client joins and TCP isolation.")
    mode.add_argument("--first-person", action="store_true",
                      help="Exercise held-item replacement, attack effects and rapid hand changes in an isolated client.")
    mode.add_argument("--lan-split", action="store_true", help="Verify the client-only and co-installed integrated LAN host paths.")
    mode.add_argument("--restart-looks", action="store_true",
                      help="Publish in a fresh world, restart both sides and verify saved looks and preferences.")
    parser.add_argument("--check-recovery", action="store_true",
                        help="With --restart-looks, check a damaged body, missing identity and missing local source.")
    parser.add_argument("--single-client", action="store_true",
                        default=os.environ.get("OPENYSM_TEST_SERIAL") == "1",
                        help="Limit rendering to 10 FPS, refuse overlapping clients and use offline inspection for restart checks.")
    parser.add_argument("--two-clients", action="store_true",
                        help="Permit a live observer but refuse a third client. Cap each at 10 FPS and one rendering worker.")
    mode.add_argument("--release-smoke", action="store_true",
                      help="Verify an offline-mode dedicated server's isolated TCP 25565, same-build client and OP4.")
    parser.add_argument("--hmi-mod", type=Path, help="With --first-person, require and exercise Hold My Items.")
    parser.add_argument("--limit-catch-up", action="store_true",
                        help="With --first-person, advance at most two game ticks per frame while sampling poses.")
    parser.add_argument("--compat-pair", choices=("current",),
                        help="With --release-smoke, verify protocol selection and synthetic saved LOOK previews.")
    parser.add_argument("--free-camera-smoke", action="store_true",
                        help="With --release-smoke and --cfs-mods, replay Tweakeroo free camera and vanilla F5.")
    parser.add_argument("--remote-pose", action="store_true",
                        help="With --release-smoke, replay remote spawn, ground contact and airborne poses.")
    parser.add_argument("--item-atlas", action="store_true",
                        help="With --release-smoke and --cfs-mods, wait for the Inventory Particles modded item atlas.")
    parser.add_argument("--carpet-mod", type=Path, help="With --release-smoke, test ordinary Carpet bots on a dedicated server.")
    parser.add_argument("--carpet-model", type=Path, help="Also switch to a supplied local .ysm on a bot; do not distribute the file.")
    parser.add_argument("--gca-mod", type=Path, help="With --carpet-mod, also open and click the real GCA inventory.")
    parser.add_argument("--carpet-audience", nargs="?", const="default", choices=("default", "persist"),
                        help="With --carpet-mod, test observers, real login, shadow and restart (persist: save actions).")
    parser.add_argument("--carpet-disconnect", action="store_true",
                        help="With --carpet-audience, install a server probe to disconnect the viewer during reconciliation.")
    mode.add_argument("--appearance-handshake", choices=("late-policy", "reload-directory", "older-server", "newer-server"),
                      help="Verify a delayed policy or a safe fallback when the peer has no common appearance channel.")
    mode.add_argument("--old-peer", type=Path, help="Run ViewerA with the historical .2 JAR and verify isolation.")
    mode.add_argument("--coinstall", type=Path, help="Require Fabric Loader to reject the supplied old JAR beside the standalone JAR.")
    mode.add_argument("--actions", action="store_true", help="Verify model playback, home permissions and reconnect appearance.")
    parser.add_argument("--settings-only", action="store_true", help="With --actions, run only the client settings interaction and restart smoke.")
    mode.add_argument("--experience", action="store_true",
                      help="Verify visual continuity during a staged reconnect and the OP inspection UI.")
    mode.add_argument("--lod-player-smoke", action="store_true",
                      help="Verify remote player LOD against full third-person self and picker previews in the same session.")
    mode.add_argument("--local-model", type=Path, help="Test an explicitly supplied folder, .ysm, .mxc, .zip or .7z model in isolated clients.")
    mode.add_argument("--staged-upload", action="store_true", help="Exercise disk staging with a generated package larger than 4 MiB.")
    mode.add_argument("--stress-rounds", type=int, nargs="?", const=6, choices=range(2, 13), metavar="2..12",
                      help="Run six real clients with simultaneous model publication (default six rounds).")
    mode.add_argument("--default-mode", action="store_true", help="Verify the OP default mode, saved choices and restart.")
    mode.add_argument("--restart-policy", action="store_true",
                      help="Verify the upload cap across restart, restoration and management of a saved offline player.")
    mode.add_argument("--maid-mod", type=Path, metavar="PATH",
                      help="Verify real per-maid appearance with the Liequan JAR.")
    parser.add_argument("--maid-model", type=Path, metavar="YSM", help="With --maid-mod, replay sitting and standing using a supplied .ysm in an isolated client.")
    parser.add_argument("--crowd-bench", choices=("off", "geometry"),
                        help="With --maid-mod or --cfs-mods, measure one fixed 24-maid scene in a fresh JVM.")
    parser.add_argument("--crowd-real-look", action="append", type=Path, default=[], metavar="MAID_JSON",
                        help="Supply six saved Public LOOK records for a fixed-camera steady-state replay with --crowd-bench off.")
    parser.add_argument("--crowd-texture-size", type=int, choices=(256, 1024, 2048), default=256,
                        help="Square fixture texture size; the crowd geometry and camera are unchanged.")
    parser.add_argument("--crowd-mesh-details", type=int, choices=(8, 64), default=8,
                        help="Detail cubes per fixture strand; the texture size and camera are unchanged.")
    parser.add_argument("--crowd-expect-worker-textures", action="store_true",
                        help="Require every uploaded large crowd texture to have been decoded off the render thread.")
    parser.add_argument("--crowd-test-worker-retry", action="store_true",
                        help="Fail one background texture decode and require the visible crowd to recover without a reload.")
    parser.add_argument("--crowd-verify-motion", action="store_true",
                        help="Verify submitted motion, timeline and bone expressions, and seat/rider offsets in the crowd scene.")
    parser.add_argument("--crowd-verify-policy", action="store_true",
                        help="After --crowd-bench geometry, replay live trigger/threshold changes in the same world.")
    parser.add_argument("--maid-item-smoke", action="store_true", help="With --maid-mod or --cfs-mods, verify Liequan item sync and display rendering.")
    parser.add_argument("--maid-libjf", type=Path, metavar="JAR", help="With --maid-mod --maid-item-smoke, add LibJF only to the publisher for a paired compatibility test.")
    parser.add_argument("--maid-resurrection", action="store_true",
                        help="With --cfs-mods --maid-item-smoke, verify native death-film altar revival with and without look expiry.")
    parser.add_argument("--maid-crash-recovery", action="store_true",
                        help="With --maid-resurrection, reproduce both save orders across an abrupt isolated JVM restart.")
    parser.add_argument("--maid-storage-probe", action="store_true",
                        help="With --cfs-mods --maid-item-smoke, compare native slab and photo storage with a normal world reload.")
    parser.add_argument("--cfs-mods", type=Path, metavar="DIR",
                        help="Stage the CFS source mods read-only for split --maid-item-smoke, --release-smoke, or --experience --bundled-models --model-motion.")
    parser.add_argument("--maid-config-api", type=Path, metavar="PATH",
                        help="Liequan's Forge Config API Port JAR (defaults to the sole matching sibling JAR).")
    parser.add_argument("--action-source", type=Path, help="Use an exported MXC of the generated action fixture with --actions.")
    parser.add_argument("--player-cache", action="store_true", help="Verify per-player disk cache replacement in the main scenario.")
    parser.add_argument("--picker-refresh", action="store_true", help="Exercise rescanning the model picker with --experience.")
    parser.add_argument("--bundled-models", action="store_true", help="With --experience, isolate the bundled Alex and Steve body rendering test.")
    parser.add_argument("--model-motion", action="store_true", help="Check observed animation state for an isolated imported model.")
    parser.add_argument("--motion-walk", type=int, metavar="ACTION_SLOT", help="Walk after playing the given zero-based imported-model action slot.")
    parser.add_argument("--model-id", help="Authored ID when the chosen archive contains wrapped or grouped models.")
    parser.add_argument("--minimum-fabric", action="store_true", help="Run on the minimum supported Fabric Loader and API.")
    parser.add_argument("--native", action="store_true", help="Use the packaged OpenYSM native renderer and require it to load on all clients.")
    parser.add_argument("--wan", action="store_true", help="Apply seeded delay and loss to the isolated loopback only.")
    parser.add_argument("--timeout", type=int, default=240, help="Seconds allowed per stage.")
    parser.add_argument("--evidence-dir", type=Path, help="Save the scenario, GameTest XML and I/O counters outside the temporary instance.")
    parser.add_argument("--keep-work", action="store_true", help="Retain the isolated instance and full logs for debugging.")
    args = parser.parse_args()
    if args.single_client and args.two_clients:
        parser.error("Cannot combine --two-clients with --single-client or OPENYSM_TEST_SERIAL=1")
    if args.hmi_mod and not args.first_person:
        parser.error("--hmi-mod requires --first-person")
    if args.limit_catch_up and not args.first_person:
        parser.error("--limit-catch-up requires --first-person")
    if args.remote_pose and (not args.release_smoke or args.carpet_mod or args.free_camera_smoke):
        parser.error("--remote-pose requires --release-smoke without Carpet or free camera probes")
    if args.first_person and (args.crowd_bench or args.player_cache or args.wan):
        parser.error("--first-person is an isolated single-player scenario")
    if args.carpet_mod and (not args.release_smoke or args.cfs_mods or args.compat_pair):
        parser.error("--carpet-mod requires a standalone --release-smoke")
    if args.gca_mod and not args.carpet_mod:
        parser.error("--gca-mod requires --carpet-mod")
    if args.carpet_audience and not args.carpet_mod:
        parser.error("--carpet-audience requires --carpet-mod")
    if args.carpet_disconnect and not args.carpet_audience:
        parser.error("--carpet-disconnect requires --carpet-audience")
    if args.carpet_model and (not args.carpet_mod or args.carpet_model.suffix.lower() != '.ysm'):
        parser.error("--carpet-model requires --carpet-mod and a .ysm file")
    if args.check_recovery and not args.restart_looks:
        parser.error("--check-recovery requires --restart-looks")
    if args.restart_looks and (not args.server_mod or args.cfs_mods or args.maid_mod or args.crowd_bench):
        parser.error("--restart-looks requires standalone split JARs on both ends")
    if args.compat_pair and (not args.release_smoke or args.cfs_mods):
        parser.error("--compat-pair requires a standalone --release-smoke")
    if args.restart_looks or args.compat_pair:
        from compat_matrix import require_supported
        if not args.server_mod:
            parser.error("Current-pair checks require a split --server-mod")
        try:
            require_supported(args.mod, "client")
            require_supported(args.server_mod, "server")
        except (ValueError, OSError) as error:
            parser.error(str(error))
    if args.free_camera_smoke and not (args.release_smoke and args.cfs_mods):
        parser.error("--free-camera-smoke requires --release-smoke and --cfs-mods")
    if args.item_atlas and not (args.release_smoke and args.cfs_mods):
        parser.error("--item-atlas requires --release-smoke and --cfs-mods")
    if args.settings_only and not args.actions:
        parser.error("--settings-only requires --actions")
    if (args.first_person or args.lan_split or args.release_smoke) and not args.server_mod:
        parser.error("--first-person, --lan-split and --release-smoke require split client and server JARs")
    if args.appearance_handshake in ("older-server", "newer-server") and not args.server_mod:
        parser.error("Testing unmatched channels requires --server-mod")
    if args.appearance_handshake and args.player_cache:
        parser.error("--player-cache needs a publication scenario, not a handshake")
    if args.maid_model and (not args.maid_mod or args.maid_model.suffix.lower() != ".ysm"):
        parser.error("--maid-model requires --maid-mod and a .ysm file")
    if args.crowd_bench and (not (args.maid_mod or args.cfs_mods) or not args.server_mod or not args.evidence_dir
                             or any((args.maid_model, args.maid_item_smoke, args.maid_resurrection, args.maid_storage_probe,
                                     args.bind_smoke, args.lan_split, args.appearance_handshake, args.old_peer, args.coinstall,
                                     args.release_smoke, args.actions, args.experience, args.lod_player_smoke, args.local_model, args.staged_upload,
                                     args.stress_rounds, args.default_mode, args.restart_policy,
                                     args.player_cache, args.wan))):
        parser.error("--crowd-bench requires split JARs, --evidence-dir and a maid source; do not combine scenarios")
    if args.lod_player_smoke and (not args.server_mod or not args.evidence_dir or args.evidence_dir.exists()):
        parser.error("--lod-player-smoke requires split JARs and a new --evidence-dir")
    if args.crowd_real_look and (len(args.crowd_real_look) != 6 or args.crowd_bench != "off"
                                 or args.crowd_verify_policy or args.crowd_verify_motion or args.crowd_expect_worker_textures
                                 or args.crowd_texture_size != 256 or args.crowd_mesh_details != 8):
        parser.error("--crowd-real-look requires six records and --crowd-bench off without synthetic fixture options")
    if args.crowd_texture_size != 256 and not args.crowd_bench:
        parser.error("--crowd-texture-size requires --crowd-bench")
    if args.crowd_mesh_details != 8 and not args.crowd_bench:
        parser.error("--crowd-mesh-details requires --crowd-bench")
    if args.crowd_expect_worker_textures and (not args.crowd_bench or args.crowd_texture_size == 256):
        parser.error("--crowd-expect-worker-textures requires --crowd-bench and --crowd-texture-size 1024 or 2048")
    if args.crowd_test_worker_retry and not args.crowd_expect_worker_textures:
        parser.error("--crowd-test-worker-retry requires --crowd-expect-worker-textures")
    if args.crowd_verify_motion and not args.crowd_bench:
        parser.error("--crowd-verify-motion requires --crowd-bench")
    if args.crowd_verify_policy and (args.crowd_bench != "geometry" or args.crowd_verify_motion):
        parser.error("--crowd-verify-policy requires --crowd-bench geometry without --crowd-verify-motion")
    if args.crowd_bench and args.evidence_dir.exists():
        parser.error("--crowd-bench requires a new evidence directory")
    if args.cfs_mods:
        bundled_motion = args.experience and args.bundled_models and args.model_motion
        if not args.server_mod or not (args.maid_item_smoke or args.release_smoke or bundled_motion or args.crowd_bench):
            parser.error("--cfs-mods requires split JARs and the maid-item, release, bundled motion or crowd benchmark scenario")
        if args.maid_mod or args.maid_config_api or args.minimum_fabric:
            parser.error("--cfs-mods supplies all external mods; do not use --maid-mod, --maid-config-api or --minimum-fabric")
        if args.maid_item_smoke and any((args.bind_smoke, args.lan_split, args.appearance_handshake, args.old_peer,
                                       args.coinstall, args.actions, args.experience, args.local_model, args.staged_upload,
                                       args.stress_rounds, args.default_mode, args.restart_policy)):
            parser.error("CFS --maid-item-smoke cannot be combined with another scenario")
    if args.maid_storage_probe and not (args.cfs_mods and args.maid_item_smoke and not args.maid_resurrection):
        parser.error("--maid-storage-probe requires --cfs-mods --maid-item-smoke without --maid-resurrection")
    if args.maid_crash_recovery and not args.maid_resurrection:
        parser.error("--maid-crash-recovery requires --maid-resurrection")
    if args.maid_resurrection and not (args.cfs_mods and args.maid_item_smoke):
        parser.error("--maid-resurrection requires --cfs-mods --maid-item-smoke")
    if args.maid_libjf and not (args.maid_mod and args.maid_item_smoke):
        parser.error("--maid-libjf requires --maid-mod and --maid-item-smoke")
    if args.single_client and (args.maid_libjf or args.carpet_model and args.carpet_audience):
        parser.error("Paired model or LibJF comparisons require two simultaneous clients")
    supports_single = any((args.release_smoke, args.restart_looks, args.first_person, args.lan_split,
                           args.appearance_handshake, args.maid_item_smoke, args.crowd_bench, args.coinstall))
    if args.single_client and not supports_single:
        parser.error("This scenario requires multiple simultaneous clients. Choose a single-client scenario such as "
                     "--release-smoke, --restart-looks, --appearance-handshake or --first-person.")
    if args.two_clients and not (supports_single or args.lod_player_smoke or args.maid_model):
        parser.error("This scenario requires more than two simultaneous clients")
    if args.maid_config_api and not args.maid_mod:
        parser.error("--maid-config-api requires --maid-mod")
    if args.maid_item_smoke and (not (args.maid_mod or args.cfs_mods) or args.maid_model or args.release_smoke):
        parser.error("--maid-item-smoke requires --maid-mod or --cfs-mods and cannot be combined with --maid-model or --release-smoke")
    if args.action_source and (not args.actions or args.action_source.suffix.lower() != ".mxc"):
        parser.error("--action-source requires --actions and an MXC file")
    if args.bundled_models and not args.experience:
        parser.error("--bundled-models requires --experience")
    if args.picker_refresh and not args.experience:
        parser.error("--picker-refresh requires --experience")
    if args.model_motion and not (args.local_model or args.bundled_models):
        parser.error("--model-motion requires --local-model or --experience --bundled-models")
    if args.motion_walk is not None and (not args.model_motion or not args.local_model or args.motion_walk < 0):
        parser.error("--motion-walk requires --model-motion and a nonnegative action slot")
    if args.model_id and not args.local_model:
        parser.error("--model-id requires --local-model")
    if sys.platform != "linux":
        parser.error("This harness requires Linux with unprivileged user and network namespaces.")
    if os.environ.get("OPENYSM_SHOWCASE_PARENT_NET_NS") is None:
        env = sanitized_env()
        env["OPENYSM_SHOWCASE_PARENT_NET_NS"] = os.readlink("/proc/self/ns/net")
        os.execvpe("unshare", ["unshare", "--user", "--map-root-user", "--net", "--",
                              sys.executable, str(Path(__file__).resolve()), *sys.argv[1:]], env)
    if os.readlink("/proc/self/ns/net") == os.environ["OPENYSM_SHOWCASE_PARENT_NET_NS"]:
        raise RuntimeError("Refusing to start the game outside its new network namespace")
    if {name for _, name in socket.if_nameindex()} != {"lo"}:
        raise RuntimeError("Refusing to start the game with any non-loopback network interface")
    subprocess.run(["ip", "link", "set", "dev", "lo", "up"], check=True)
    if args.wan:
        subprocess.run(["tc", "qdisc", "replace", "dev", "lo", "root", "netem", "delay", "45ms", "7ms",
                        "loss", "random", "0.2%", "seed", "4602"], check=True)
        print("Isolated loopback impairment: 45 ms ± 7 ms per packet, 0.2% loss, seed 4602.", flush=True)
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    signal.signal(signal.SIGHUP, signal.default_int_handler)
    if args.cfs_mods:
        sys.dont_write_bytecode = True
        from cfs_modpack import outside_instance
        # tempfile.gettempdir() can probe a candidate by writing to it.
        for name in ("TMPDIR", "TEMP", "TMP"):
            if os.environ.get(name):
                outside_instance(Path(os.environ[name]), args.cfs_mods)
        if args.evidence_dir is not None:
            outside_instance(args.evidence_dir, args.cfs_mods)
            if args.evidence_dir.resolve().exists():
                raise RuntimeError(f"Evidence directory already exists: {args.evidence_dir}")
    temporary_root = Path(tempfile.gettempdir()).resolve()
    if args.cfs_mods:
        outside_instance(temporary_root, args.cfs_mods)
    with ExitStack() as cleanup:
        reserve_runner(cleanup, args.single_client or args.two_clients)
        if args.keep_work:
            location = tempfile.mkdtemp(prefix="openysm-showcase-", dir=temporary_root)
        else:
            location = cleanup.enter_context(tempfile.TemporaryDirectory(prefix="openysm-showcase-", dir=temporary_root))
        work = Path(location)
        if work.resolve(strict=True) != work or work.parent != temporary_root:
            raise RuntimeError("Unexpected Showcase scratch directory")
        print(f"Showcase run directory: {work}", flush=True)
        try:
            run(args, work)
            check_crash_reports(work)
            print("FABRIC SHOWCASE PASS.", flush=True)
        finally:
            if args.evidence_dir is not None:
                export_evidence(work, args.evidence_dir)
    if not args.keep_work:
        print("Showcase temporary instance cleaned on exit.", flush=True)


def export_evidence(work, destination):
    destination = destination.resolve()
    if destination.is_relative_to(work):
        raise RuntimeError("Evidence directory must be outside the isolated instance")
    destination.mkdir(parents=True, exist_ok=False)
    for source in (work / "scenario.txt", work / "signals/free-camera-report", work / "cfs-modpack/cfs-modpack.json",
                   work / "signals/remote-pose-report", *sorted((work / "signals").glob("pose-*.txt")),
                   *sorted(work.glob("gametest*.xml")),
                   work / "signals/crowd-bench-frames", work / "crowd-report.json", work / "crowd-policy-report.json",
                    *sorted((work / "signals").glob("crowd-policy-*.csv")),
                    *sorted((work / "signals").glob("crowd-policy-real-*.png")),
                   *sorted((work / "signals").glob("lod-player-*.csv")), work / "lod-player-report.json",
                   work / "signals/lod-player-probe-status",
                   work / "signals/server-io-stats", work / "signals/maid-resurrection", work / "signals/inspection-custom.png",
                   work / "signals/inspection-renderer-version.png", work / "signals/inspection-transfer-limits.png",
                   work / "signals-restarted/inspection-offline.png",
                   *sorted(work.glob("signals*/maid-*.png")),
                   *sorted(work.glob("signals*/inspection-bundled-*.png")),
                   *sorted((work / "signals").glob("key-bindings-*"))):
        if source.is_file():
            shutil.copyfile(source, destination / source.name)
    print(f"Showcase evidence: {destination}", flush=True)


def seed_dense_look(javac, java, core_jar, target, work):
    source = work / "DenseLookSeed.java"
    classes = work / "dense-look-seed-classes"
    classes.mkdir()
    source.write_text(r'''import java.nio.file.Path;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimation;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawAnimationFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawBone;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawBoneAnimation;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawKeyframe;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;
public final class DenseLookSeed {
  public static void main(String[] args) throws Exception {
    var model = new RawYsmModel();
    model.properties.defaultTexture = "skin";
    model.mainEntity.mainModel = new RawGeometry();
    var bone = new RawBone(); bone.name = "root"; model.mainEntity.mainModel.bones.add(bone);
    var texture = new RawTexture(); texture.name = "skin"; texture.width = 1; texture.height = 1;
    texture.imageFormat = -1; texture.data = new byte[]{(byte)255, (byte)255, (byte)255, (byte)255};
    model.mainEntity.textures.put(texture.name, texture);
    var animation = new RawAnimation(); animation.name = "long"; animation.length = 26500f;
    var track = new RawBoneAnimation(); track.boneName = "root";
    var frames = new java.util.ArrayList<RawKeyframe>(530000);
    for (int i = 0; i < 530000; i++) {
      var key = new RawKeyframe(new Object[]{0f, 0f, 0f}, null);
      key.timestamp = i / 20f; frames.add(key);
    }
    track.rotation = frames; animation.boneAnimations.add(track);
    var file = new RawAnimationFile(); file.animType = 1; file.animations.put(animation.name, animation);
    model.mainEntity.animationFiles.put("main", file);
    var descriptor = LookPackage.pack(model, Path.of(args[0]), 8 * 1024 * 1024);
    System.out.println(descriptor.sha256() + "\n" + descriptor.packedBytes() + "\n" + descriptor.unpackedBytes() + "\n" + frames.size());
  }
}''', encoding="utf-8")
    subprocess.run([javac, "-proc:none", "--release", "25", "-encoding", "UTF-8",
                    "-classpath", str(core_jar), "-d", str(classes), str(source)], cwd=work, check=True)
    target.parent.mkdir(parents=True, exist_ok=True)
    packed = subprocess.run([java, "-cp", classpath([classes, core_jar]), "DenseLookSeed", str(target)],
                            cwd=work, check=True, capture_output=True, text=True).stdout.splitlines()
    # Exercise a dense stream of real keyframes in a small packed frame.
    if len(packed) != 4 or int(packed[3]) != 530000 or int(packed[1]) >= 1 << 20:
        raise RuntimeError("Dense synthetic LOOK generator returned an invalid descriptor")
    return dict(sha256=packed[0], packedBytes=int(packed[1]), unpackedBytes=int(packed[2]))


def seed_compatibility(host, signals, pair, java, javac, seed_core, work):
    # Saved LOOK v5 vectors: 2x2 with short/long clips, then a
    # 2049x1 white bitmap with no animation. No external models or user state.
    frames = {'short': '59534d4c0000000528b52ffd2467050200f4023f3333333f3333330764656661756c7400428003000104736b696e0202ff0001046d61696e010477616c6b013f80000600c1b64077c04140c26ef0002c01eb400952',
              'long': '59534d4c0000000528b52ffd24670d020004033f3333333f3333330764656661756c7400428003000104736b696e0202ff0001046d61696e010477616c6b0147afc800060040114027c16940ec6ef0002c017748b083',
              'wide': '59534d4c0000000528b52ffd64491fbd010074023f3333333f3333330764656661756c7400428003000104736b696e811001ff000000000000000005000000f0081c0424ec060fc012130d1d42'}
    from scenario import seed_saved_looks
    saved = seed_saved_looks(host)
    for fixture, encoded in frames.items():
        body = bytes.fromhex(encoded)
        digest = hashlib.sha256(body).hexdigest()
        blob = str(uuid.uuid4())
        (saved / f'{blob}.look').write_bytes(body)
        record = dict(model=f'fixture{fixture}', name=f'Probe{fixture}', texture='skin', blob=blob,
                      body=dict(sha256=digest, packedBytes=len(body), unpackedBytes=8265 if fixture == 'wide' else 103))
        (saved / f'{uuid.uuid4()}.json').write_text(json.dumps(record), encoding='utf8')
        (signals / f'hash-{fixture}').write_text(digest)
    body_path = saved / f'{uuid.uuid4()}.look'
    body = seed_dense_look(javac, java, seed_core, body_path, work)
    record = dict(model="fixturedense", name="Probedense", texture="skin", blob=body_path.stem, body=body)
    (saved / f'{uuid.uuid4()}.json').write_text(json.dumps(record), encoding='utf8')
    (signals / 'hash-dense').write_text(body['sha256'])
    (signals / 'compat-pair').write_text(pair)


def offline_profile(name):
    return uuid.UUID(bytes=hashlib.md5(f"OfflinePlayer:{name}".encode(), usedforsecurity=False).digest(), version=3)


def run_release_smoke(args, work, client, server, java_options, env, main_class, natives, assets, asset_index,
                      client_mod, server_mod, fixture, client_extras, server_extras, server_config,
                      javac, seed_core):
    if (os.readlink("/proc/self/ns/net") == os.environ.get("OPENYSM_SHOWCASE_PARENT_NET_NS")
            or {name for _, name in socket.if_nameindex()} != {"lo"}):
        raise RuntimeError("Release smoke must run in its own loopback-only network namespace")
    account = "limao996"
    profile = offline_profile(account)
    signals = work / "signals"
    signals.mkdir()
    host, visitor = work / "server", work / account
    if args.carpet_mod:
        server_extras = list(server_extras)
        for name, source in (("carpet", args.carpet_mod), ("gca", args.gca_mod)):
            if source:
                server_extras.append(shutil.copyfile(source.resolve(strict=True), work / f"{name}.jar"))
        if args.gca_mod:
            marker(signals, 'test-gca')
        if args.carpet_audience:
            marker(signals, 'test-audience')
        if args.carpet_disconnect:
            server_extras.append(fixture)
    setup_instance(host, [server_mod, *server_extras], server_config)
    persist = args.carpet_audience == "persist"
    if persist:
        config = host / "config/openysm_showcase_server-server.toml"
        config.parent.mkdir(exist_ok=True)
        with config.open("x", encoding="utf-8") as output:
            output.write("[showcase]\nPersistAnimationState = true\n")
    setup_instance(visitor, [client_mod, fixture, *client_extras])
    if args.carpet_mod:
        from scenario import make_model
        make_model(visitor, name='probe-body', with_action=True, alternate_texture=True, size=32)
        if args.carpet_model:
            source = args.carpet_model.resolve(strict=True)
            shutil.copyfile(source, visitor / 'config/openysm_showcase_client/models/custom' / source.name)
            marker(signals, 'carpet-model', source.name)
            print('Reported bot model SHA-256:', hashlib.sha256(source.read_bytes()).hexdigest(), flush=True)
    if args.compat_pair:
        seed_compatibility(host, signals, args.compat_pair, java_options[0], javac, seed_core, work)
        from scenario import make_model
        for width in (2048, 2049):
            make_model(visitor, name=f'width{width}', size=32, bitmap_width=width)
        # 530 clips with 1000 samples each exercise the full publication path.
        make_model(visitor, name='dense', size=32)
        model = visitor / 'config/openysm_showcase_client/models/custom/dense'
        rotation = {str(i / 20): [0, 0, 0] for i in range(1000)}
        clip = {'animation_length': 50, 'bones': {'head': {'rotation': rotation}}}
        (model / 'main.animation.json').write_text(json.dumps({
            'format_version': '1.8.0', 'animations': {f'test{i}': clip for i in range(530)}
        }, separators=(',', ':')), encoding='utf-8')
    (host / "eula.txt").write_text("eula=true\n")
    (host / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nop-permission-level=4\n"
        "enforce-secure-profile=false\nwhite-list=false\nenforce-whitelist=false\n"
        "enable-rcon=false\nenable-query=false\nlevel-type=minecraft:flat\nlevel-seed=249670925\n"
        "generate-structures=false\nview-distance=3\nsimulation-distance=3\ndifficulty=peaceful\npause-when-empty-seconds=0\n")
    (visitor / "options.txt").write_text("renderDistance:3\npauseOnLostFocus:false\nmaxFps:30\nsoundCategory_master:0.0\n")
    if args.free_camera_smoke:
        config = visitor / "config/openysm_showcase_client-client.toml"
        config.parent.mkdir(exist_ok=True)
        config.write_text("[general]\nEnableFirstPersonAppearance = true\n", encoding="utf-8")

    def settings(instance):
        return [*java_options, "-Djava.net.preferIPv4Stack=true", "-Xms256m",
                f"-Duser.home={instance / 'home'}", f"-Djava.io.tmpdir={instance}"]

    server_log, client_log = work / "release-server.log", work / "release-client.log"
    with ExitStack() as stack:
        server_command = [*settings(host), "-Xmx2g", "-cp", classpath(server), main_class["server"], "nogui"]
        server_process = start(stack, server_command, host, server_log, env, stdin=subprocess.PIPE)
        assert server_process.stdin is not None

        def has_log(substring):
            return substring in server_log.read_text(errors="replace")

        def console(command):
            server_process.stdin.write((command + "\n").encode())
            server_process.stdin.flush()

        def launch(name, directory, channel, log):
            return start(stack, [*settings(directory), "-Xmx1536m", f"-Dorg.lwjgl.librarypath={natives}",
                                 f"-Dshowcase.test.signals={channel}", "-cp", classpath(client), main_class["client"],
                                 "--username", name, "--uuid", str(offline_profile(name)), "--assetIndex", asset_index,
                                 "--assetsDir", str(assets), "--graphicsBackend", "opengl", "--width", "640", "--height", "480",
                                 "--quickPlayMultiplayer", "127.0.0.1:25565"], directory, log, {**env, "DISPLAY": display})

        def audience_client(name, observe=False, expect_idle=False, reported=False):
            directory = work / name
            setup_instance(directory, [client_mod, fixture, *client_extras])
            shutil.copyfile(visitor / "options.txt", directory / "options.txt")
            channel = directory / "signals"
            channel.mkdir()
            if observe:
                marker(channel, "observe", f"{bot} {model}")
                if reported:
                    marker(channel, 'reported')
                if expect_idle:
                    marker(channel, "expect-idle")
            else:
                marker(channel, "identity-client")
            peer = launch(name, directory, channel, work / f"{name}.log")
            watch.append((name, peer))
            joined = channel / "joined-non-op"
            wait_for(f"{name} PLAY as non-OP", joined.is_file, watch, args.timeout)
            if joined.read_text() != str(offline_profile(name)) or not has_log(f"{name}[/127.0.0.1:"):
                raise RuntimeError(f"Unexpected offline identity or transport for {name}")
            return channel

        def finish_client(channel):
            name, peer = watch.pop()
            marker(channel, "quit")
            if peer.wait(timeout=30) != 0:
                raise RuntimeError(f"{name} did not exit normally")

        try:
            wait_for("dedicated server Done", lambda: has_log(")! For help, type"), [("Server", server_process)], args.timeout)
            sockets = subprocess.run(["ss", "-H", "-ltn", "sport = :25565"], check=True, capture_output=True, text=True).stdout.splitlines()
            if len(sockets) != 1 or sockets[0].split()[3] != "127.0.0.1:25565":
                raise RuntimeError(f"Expected exactly one isolated listener on TCP 25565: {sockets}")
            display = start_display(stack, args.xvfb, work, env)
            client_process = launch(account, visitor, signals, client_log)
            watch = [("Server", server_process), ("Client", client_process)]
            wait_for("connected matching client with a Showcase Policy and no admin commands",
                     (signals / "joined-non-op").is_file, watch, args.timeout)
            if (signals / "joined-non-op").read_text() != str(profile) or not has_log(f"{account}[/127.0.0.1:"):
                raise RuntimeError("The logged-in profile or client transport did not match the offline account")
            if args.carpet_mod:
                server_process.stdin.write(b"carpet commandPlayer ops\n")
                if args.gca_mod:
                    server_process.stdin.write(b"carpet openFakePlayerInventory true\n")
                server_process.stdin.write(f"execute at {account} positioned ~1.3 ~ ~1 run player ProbeSide spawn\n".encode())
                server_process.stdin.write(f"execute at {account} positioned ~ ~ ~2 run player ProbeBot spawn\n".encode())
                server_process.stdin.flush()
                wait_for("tracked bot without edit permission", (signals / 'bot-protected').is_file, watch, args.timeout)
            marker(signals, "permit-save")
            server_process.stdin.write(f"op {account}\n".encode())
            server_process.stdin.flush()
            wait_for("OP owner's command tree and live save", lambda: (signals / "observed-op").is_file()
                     and has_log(f"[{account}: Saved the game]"), watch, args.timeout)
            operators = json.loads((host / "ops.json").read_text())
            if operators != [{"uuid": str(profile), "name": account, "level": 4, "bypassesPlayerLimit": False}]:
                raise RuntimeError("The isolated server did not persist exactly the expected offline OP4 profile")
            if (signals / "observed-op").read_text() != str(profile) or not has_log(f"Made {account} a server operator"):
                raise RuntimeError("The same connected player did not receive administrator commands")
            extra_report = ""
            if args.remote_pose:
                console("fill -2 80 -2 3 80 5 minecraft:stone")
                console("tp limao996 0.5 81 3.5 180 8")
                console("setblock 1 80 0 minecraft:stone_slab[type=bottom]")
                marker(signals, "remote-pose")
                result = signals / "remote-pose-report"
                wait_for("remote player pose replay", result.is_file, watch, args.timeout)
                extra_report += result.read_text()
                if args.two_clients:
                    target = audience_client("PoseStand")
                    console("tp PoseStand 0.5 81 0.5 0 0")
                    marker(signals, "pose-target", str(offline_profile("PoseStand")))
                    for label in ("first", "return", "resume"):
                        if label == "return":
                            console("forceload add 160 3")
                            console("setblock 160 80 3 minecraft:stone")
                            console("tp limao996 160.5 81 3.5 180 8")
                            wait_for("untracking standing player", (signals / "pose-detached").is_file, watch, args.timeout)
                            console("tp limao996 0.5 81 3.5 180 8")
                        frame = signals / f"pose-{label}.txt"
                        wait_for(f"standing player world render ({label})", frame.is_file, watch, args.timeout)
                        extra_report += frame.read_text()
                    finish_client(target)
                if "REMOTE POSE PASS\n" not in extra_report or "FAIL" in extra_report:
                    raise RuntimeError(extra_report)
                backend = "openysm.cpp SIMD" if args.native else "Java"
                for log in ([client_log, work / "PoseStand.log"] if args.two_clients else [client_log]):
                    if f"OpenYSM renderer: {backend}" not in log.read_text(errors="replace"):
                        raise RuntimeError(f"Expected {backend} in {log.name}")
                extra_report += f"Remote pose renderer verified: {backend}.\n"
            if args.carpet_model:
                wait_for('owner drawing the supplied public bot body', (signals / 'bot-reported').is_file, watch, args.timeout)
                bot = uuid.UUID((signals / 'bot-protected').read_text())
                model = (signals / 'bot-reported').read_text()
                if not re.fullmatch(r'showcase:[0-9a-f]{64}', model):
                    raise RuntimeError('Expected a custom LOOK for the supplied file')
                if args.carpet_audience:
                    observer = audience_client('ModelViewer', observe=True, reported=True)
                    console(f'execute at {account} run tp ModelViewer ~-2 ~ ~1')
                    wait_for('observer drawing the supplied bot body', (observer / 'draw-reported').is_file, watch, args.timeout)
                    finish_client(observer)
                print(f'Reported bot submitted: {model}, separate observer={bool(args.carpet_audience)}', flush=True)
                marker(signals, 'reported-ready')
            if args.carpet_audience:
                wait_for("published locked bot", (signals / "bot-surface").is_file, watch, args.timeout)
                bot = uuid.UUID((signals / "bot-protected").read_text())
                model = (signals / "bot-surface").read_text()
                if bot != offline_profile("ProbeBot") or not re.fullmatch(r"showcase:[0-9a-f]{64}", model):
                    raise RuntimeError(f"Expected an offline bot UUID and custom LOOK digest, got {bot} {model}")
                if not args.single_client:
                    viewer = audience_client("ProbeViewer", observe=True)
                    console(f"execute at {account} run tp ProbeViewer ~-2 ~ ~1")
                    wait_for("late observer drawing locked extra2", (viewer / "draw-surface").is_file, watch, args.timeout)
                marker(signals, "viewer-ready")
            if args.carpet_audience and not args.single_client:
                wait_for("observer drawing the texture update", (viewer / "draw-accent").is_file, watch, args.timeout)
                if args.carpet_disconnect:
                    marker(host, "disconnect-request")
                    wait_for("first peer in Carpet reconciliation", (host / "disconnect-ready").is_file, watch, 10)
                finish_client(viewer)
                if args.carpet_disconnect:
                    wait_for("observer cleanup after reconciliation", (host / "disconnect-complete").is_file, watch, 10)
                    extra_report += "The viewer disconnected off-thread during reconciliation. A later pass saw only the owner.\n"
            if args.carpet_mod:
                wait_for("bot model, command and aimed wheel", (signals / 'bot-wheel').is_file, watch, args.timeout)
                console("carpet commandPlayer false")
                wait_for("revocation while editing the bot", (signals / 'bot-pass').is_file, watch, args.timeout)
                extra_report += (signals / 'bot-pass').read_text() + '\n'
            if args.carpet_audience and not args.single_client:
                console("carpet commandPlayer ops")
                marker(signals, "swap-identity")
                wait_for("old bot binding removed", (signals / "bot-removed").is_file, watch, args.timeout)
                human = audience_client("ProbeBot")
                if (signals / "bot-removed").read_text() != (human / "joined-non-op").read_text():
                    raise RuntimeError("The real player did not reuse the bot UUID")
                for kind, count in (("human", 2), ("shadow", 4)):
                    if kind == "shadow":
                        console("player ProbeBot shadow")
                    wait_for(f"skin and action denied on {kind}", lambda: (signals / f"{kind}-denied").is_file()
                             and client_log.read_text(errors="replace").count("不能是真人或影子") >= count,
                             watch, args.timeout)
                if server_log.read_text(errors="replace").count("ProbeBot[local] logged in") != 2:
                    raise RuntimeError("Expected both ordinary and shadow Carpet logins")
                finish_client(human)
                extra_report += (f"Non-OP drew {bot} {model} with locked extra2 on surface then accent. "
                                 "OP denied skin/action on same-UUID human and shadow; previous bot editor expired.\n")
            if args.free_camera_smoke:
                proof = signals / "free-camera-report"
                wait_for("Tweakeroo free camera, world body and restored first person", proof.is_file, watch, args.timeout)
                extra_report = proof.read_text(encoding="utf-8")
            if args.item_atlas:
                wait_for("Inventory Particles modded item atlas",
                         lambda: modded_atlas_ready(client_log.read_text(errors="replace")), watch, args.timeout)
            if args.compat_pair:
                wait_for("saved LOOK compatibility", (signals / 'compat-pass').is_file, watch, args.timeout)
                if has_log('Upload rejected:'):
                    raise RuntimeError('An upload fixture failed server-side validation')
                extra_report += (signals / 'compat-pass').read_text() + '\n'
            marker(signals, "permit-stop")
            if (server_process.wait(timeout=args.timeout) != 0 or not has_log(f"[{account}: Stopping the server]")
                    or not saved_on_shutdown(server_log.read_text(errors="replace"))):
                raise RuntimeError("The OP client did not stop and save the isolated server normally")
            marker(signals, "quit")
            if client_process.wait(timeout=30) != 0:
                raise RuntimeError("The release probe client did not exit normally")
            if args.item_atlas:
                if not modded_atlas_ready(client_log.read_text(errors="replace")):
                    raise RuntimeError("Modded item atlas did not finish before shutdown")
                extra_report += "Inventory Particles finished the modded item atlas with Liequan installed.\n"
            if args.carpet_mod:
                records = host / 'world/openysm_showcase_server/saved-looks'
                bot = uuid.UUID((signals / 'bot-protected').read_text())
                record = records / f'maid-{bot}.json'
                saved = json.loads(record.read_text())
                side = uuid.UUID((signals / 'bot-neighbor').read_text())
                neighbor = records / f'maid-{side}.json'
                other = json.loads(neighbor.read_text())
                if other.get('carpetBot') is not True or other.get('maidMode') != 'VANILLA' or other.get('model') != '':
                    raise RuntimeError('The explicit vanilla preference was not preserved independently')
                expected = {record, neighbor}
                if persist:
                    motion = records / 'motion.json'
                    expected.add(motion)
                    item, = json.loads(motion.read_text())['drafts']
                    if (item['scope'] != {'entity': str(bot), 'maid': True, 'body': {'model': '', 'hash': saved['body']['sha256']}}
                            or item['draft']['locked'] is not True or item['draft']['action']['name'] != 'extra2'):
                        raise RuntimeError('Saved loop was not bound to the correct controlled entity and LOOK')
                if (set(records.glob('*.json')) != expected or saved.get('carpetBot') is not True
                        or saved.get('maidMode') != 'PUBLIC' or saved.get('texture') != 'accent'):
                    raise RuntimeError('Unexpected saved bot appearance or extra records')
                extra_report += 'Shutdown preserved one public bot and one explicit vanilla preference.\n'
            if args.carpet_audience:
                server_log = work / "release-restarted.log"
                server_process = start(stack, server_command, host, server_log, env, stdin=subprocess.PIPE)
                watch = [("Restarted server", server_process)]
                wait_for("dedicated reboot", lambda: has_log(")! For help, type"), watch, args.timeout)
                console("carpet commandPlayer ops")
                cold = audience_client("ProbeCold", observe=True, expect_idle=not persist)
                console("execute at ProbeCold positioned ~ ~ ~3 run player ProbeBot spawn")
                wait_for("cold viewer drawing the restored bot", (cold / "draw-accent").is_file, watch, args.timeout)
                if args.carpet_disconnect and args.single_client:
                    marker(host, "disconnect-request", "ProbeCold")
                    wait_for("cold viewer in Carpet reconciliation", (host / "disconnect-ready").is_file, watch, args.timeout)
                finish_client(cold)
                if args.carpet_disconnect and args.single_client:
                    wait_for("last peer removed after reconciliation", (host / "disconnect-complete").is_file, watch, args.timeout)
                    extra_report += "The last viewer disconnected off-thread during reconciliation. The active iterator stayed valid and the next pass was empty.\n"
                console("stop")
                if server_process.wait(timeout=args.timeout) != 0 or not saved_on_shutdown(server_log.read_text(errors="replace")):
                    raise RuntimeError("Restarted server did not save and stop cleanly")
                state = "resumed locked extra2" if persist else "idle with no lock (default)"
                extra_report += f"Fresh server and observer JVMs restored the same bot, LOOK digest and accent: {state}.\n"
            probe = "Carpet disconnect probe" if args.carpet_disconnect else "no server fixture"
            report = (f"Ordinary Fabric dedicated server ({probe}) listened at {sockets[0].split()[3]}.\n"
                      f"{account} entered PLAY and negotiated Showcase with offline UUID {profile}.\n"
                      "Owner commands were absent as non-OP. Console granted OP4; the same client saved and stopped the server.\n"
                      "ops.json level 4 matched the connected account; all JVMs exited 0 and all dimensions were saved.\n"
                      f"{extra_report}FABRIC RELEASE SMOKE PASS.\n")
            (work / "scenario.txt").write_text(report, encoding="utf-8")
            print(report, end="", flush=True)
        finally:
            # A failed test must still first attempt a graceful shutdown of its isolated server.
            if server_process.poll() is None:
                try:
                    server_process.stdin.write(b"stop\n")
                    server_process.stdin.flush()
                    server_process.wait(timeout=30)
                except (OSError, subprocess.TimeoutExpired):
                    pass  # ExitStack terminates any remaining test process.


def run_lan_split(args, work, client, java_options, env, client_main, api, natives, assets, asset_index,
                  client_mod, server_mod, fixture):
    signals = work / "signals"
    signals.mkdir()
    port = available_port()
    if port == 25565:
        raise RuntimeError("Refusing to use the player-facing port for an isolated test")
    for role in ("Solo", "Publisher", "Guest"):
        setup_instance(work / role, [client_mod, api, fixture, *([server_mod] if role == "Publisher" else [])])
        (work / role / "options.txt").write_text("renderDistance:6\nsimulationDistance:5\n"
                                                "pauseOnLostFocus:false\nmaxFps:30\nsoundCategory_master:0.0\n")

    def record(text):
        print(text, flush=True)
        with (work / "scenario.txt").open("a", encoding="utf-8") as report:
            report.write(text + "\n")

    with ExitStack() as stack:
        env = {**env, "DISPLAY": start_display(stack, args.xvfb, work, env)}

        def boot(role, suffix="", *quick, create_world=True):
            directory = work / role
            profile = uuid.UUID(bytes=hashlib.md5(f"OfflinePlayer:{role}".encode(), usedforsecurity=False).digest(), version=3)
            options = [*java_options, "-Xms256m", "-Xmx1536m", f"-Duser.home={directory / 'home'}",
                       f"-Djava.io.tmpdir={directory}", f"-Dorg.lwjgl.librarypath={natives}",
                       f"-Dshowcase.test.role={role}", f"-Dshowcase.test.signals={signals}",
                       f"-Dshowcase.test.port={port}", f"-Dshowcase.test.createWorld={str(create_world).lower()}",
                       "-cp", classpath(client), client_main, "--username", role, "--uuid", str(profile),
                       "--assetIndex", asset_index, "--assetsDir", str(assets), "--graphicsBackend", "opengl",
                       "--width", "640", "--height", "480", *quick]
            return start(stack, options, directory, work / f"{role}{suffix}.log", env)

        def see(marker_name, watch):
            wait_for(marker_name, (signals / marker_name).is_file, watch, args.timeout)

        def stop(role, process):
            marker(signals, f"stop-{role}")
            if process.wait(timeout=45) != 0:
                raise RuntimeError(f"{role} failed to shut down normally")
            (signals / f"stop-{role}").unlink()

        solo = boot("Solo")
        see("solo-local-selected", [("Solo", solo)])
        stop("Solo", solo)
        solo = boot("Solo", "-reopen", create_world=False)
        see("solo-local-restored", [("Solo", solo)])
        marker(signals, "publish-Solo")
        see("solo-no-server-policy", [("Solo", solo)])
        stop("Solo", solo)
        if (work / "Solo/config/openysm_showcase_server").exists() or any((work / "Solo/saves").glob("*/openysm_showcase_server")):
            raise RuntimeError("Client-only world wrote server-owned data")
        record("Client-only installed: selected Alex in a new world, reopened with selection, no Policy after vanilla LAN and no server directory.")

        host = boot("Publisher")
        see("closed-policy-gate", [("Publisher", host)])
        marker(signals, "publish-Publisher")
        see("published-Publisher", [("Publisher", host)])
        watch = [("Publisher", host)]
        if not args.single_client:
            guest = boot("Guest", "", "--quickPlayMultiplayer", f"127.0.0.1:{port}")
            watch.append(("Guest", guest))
        see("host-policy", watch)
        see("host-applied", watch)
        if not args.single_client:
            see("guest-rendered-host", watch)
            record("Client-only TCP guest submitted host's chosen public geometry: " + (signals / "guest-rendered-host").read_text())
        else:
            record("Single-client LAN check covers the solo world and host only. No TCP guest was launched.")
        marker(signals, "unpublish")
        see("host-unpublished", [("Publisher", host)])
        if not args.single_client:
            stop("Guest", guest)
        stop("Publisher", host)
        record("Co-installed closed world rejected Public; vanilla LAN enabled the memory-link policy, and unpublishing cleared it.")
        record("FABRIC LAN SPLIT PASS.")


def run(args, work):
    cfs = server_config = None
    if args.cfs_mods:
        import cfs_modpack
        stage = work / "cfs-modpack"
        cfs = cfs_modpack.stage(args.cfs_mods, stage, {"client": args.mod, "server": args.server_mod},
                                require_maid=bool(args.maid_item_smoke or args.crowd_bench))
        server_config = stage / "server/config"
        mod = cfs["client"].pop("openysm_showcase_client")
        server_mod = cfs["server"].pop("openysm_showcase_server")
    else:
        source_mod = args.mod.resolve(strict=True)
        mod = work / ("fixture-input-" + source_mod.name)
        shutil.copyfile(source_mod, mod)
        server_mod = mod
        if args.server_mod:
            server_source = args.server_mod.resolve(strict=True)
            server_mod = work / ("server-input-" + server_source.name)
            shutil.copyfile(server_source, server_mod)
    print(f"OpenYSM SHA-256: {hashlib.sha256(mod.read_bytes()).hexdigest()}", flush=True)
    if args.server_mod:
        print(f"Dedicated server OpenYSM SHA-256: {hashlib.sha256(server_mod.read_bytes()).hexdigest()}", flush=True)
    restart_policy = args.restart_policy
    java_home = args.jdk or os.environ.get("JAVA_HOME")
    java = str(Path(java_home).resolve() / "bin/java") if java_home else "java"
    javac = str(Path(java_home).resolve() / "bin/javac") if java_home else "javac"
    fabric_versions = MINIMUM_FABRIC if args.minimum_fabric else (LOADER, API, GAMETEST)
    maid = args.maid_mod is not None or (args.cfs_mods is not None and (args.maid_item_smoke or args.crowd_bench))
    if cfs:
        fabric_versions = (cfs_modpack.LOADER, cfs_modpack.API, GAMETEST)
    print(f"Fabric Loader {fabric_versions[0]}, Fabric API {fabric_versions[1]}, GameTest {fabric_versions[2]}.", flush=True)
    client, server, api, gametest, natives, assets, asset_index, main_class = launch_inputs(
        args.gradle_home.resolve(), work, fabric_versions, api_override=cfs["client"]["fabric-api"] if cfs else None)
    if cfs:
        maid_mods = [cfs["client"][mod_id] for mod_id in ("touhoulittlemaid-liequan", "forgeconfigapiport")] if maid else []
        client_extras, server_extras = (list(cfs[side].values()) for side in ("client", "server"))
    else:
        maid_mods = copy_maid_mods(args.maid_mod, args.maid_config_api, work) if maid else []
        client_extras = server_extras = [api, *maid_mods]
    mode = ("restart-looks" if args.restart_looks else "first-person" if args.first_person else "crowd-bench" if args.crowd_bench
            else "release-smoke" if args.release_smoke else "lan-split" if args.lan_split else "maid" if maid
            else "lod-player" if args.lod_player_smoke else "smoke" if args.bind_smoke else "actions" if args.actions else "experience" if args.experience
            else "handshake" if args.appearance_handshake else "model-motion" if args.model_motion
            else "restart-policy" if restart_policy or args.default_mode else "current")
    env = sanitized_env()
    processors = 2 if args.stress_rounds or args.single_client or args.two_clients else 4
    if args.single_client or args.two_clients:
        env["OPENYSM_TEST_SERIAL" if args.single_client else "OPENYSM_TEST_PAIR"] = "1"
        env["LP_NUM_THREADS"] = "1"
    elif args.stress_rounds:
        env["LP_NUM_THREADS"] = "2"
    java_options = [java, "--enable-native-access=ALL-UNNAMED", f"-XX:ActiveProcessorCount={processors}",
                    "-Dfile.encoding=UTF-8",
                    *[f"-Dminecraft.api.{name}.host=http://127.0.0.1:1"
                      for name in ("session", "services", "profiles")]]
    if not args.native:
        java_options.append("-Dopenysm.showcase.disableNative=true")
    if args.coinstall:
        run_coinstall(args, work, java_options, env, server, main_class["server"], api, mod)
        return
    compile_sides = ()
    client_fixture_core = ()
    seed_core = None
    with zipfile.ZipFile(mod) as client_jar:
        client_metadata = json.loads(client_jar.read("fabric.mod.json"))
        if client_metadata["id"] == "openysm_showcase_client":
            with zipfile.ZipFile(server_mod) as server_jar:
                server_metadata = json.loads(server_jar.read("fabric.mod.json"))
                if server_metadata["id"] != "openysm_showcase_server" and not (
                        args.appearance_handshake and server_metadata["id"] == "openysm_showcase"):
                    raise RuntimeError("Split harness requires --server-mod with the server distribution")
                client_core, = (item["file"] for item in client_metadata["jars"])
                core = client_jar.read(client_core)
                if server_metadata["id"] == "openysm_showcase_server":
                    server_core, = (item["file"] for item in server_metadata["jars"])
                    if args.compat_pair:
                        seed_core = work / 'fixture-server-core.jar'
                        seed_core.write_bytes(server_jar.read(server_core))
                    if (core != server_jar.read(server_core) and not args.appearance_handshake
                            and args.compat_pair is None):
                        raise RuntimeError("This fixture requires matching embedded cores; use --appearance-handshake to test independent TCP releases")
                embedded_core = work / "fixture-compile-core.jar"
                embedded_core.write_bytes(core)
                client_fixture_core = (embedded_core,)
                compile_sides = (*client_fixture_core, server_mod)
                if args.lod_player_smoke or args.first_person:
                    # javac cannot look inside the dependencies used for config and typed mixin probes.
                    loader, = (path for path in client if path.name == f"fabric-loader-{fabric_versions[0]}.jar")
                    for outer, prefix in ((embedded_core, "forge-config-api-port-"), (loader, "mixinextras-fabric-")):
                        with zipfile.ZipFile(outer) as archive:
                            nested, = (name for name in archive.namelist()
                                       if name.startswith(f"META-INF/jars/{prefix}") and name.endswith(".jar"))
                            target = work / Path(nested).name
                            target.write_bytes(archive.read(nested))
                        compile_sides += (target,)
        elif args.appearance_handshake:
            with zipfile.ZipFile(server_mod) as server_jar:
                if json.loads(server_jar.read("fabric.mod.json"))["id"] == "openysm_showcase_server":
                    compile_sides = (server_mod,)
    # The compatibility fixture intentionally spans two installations; neither peer gets the other peer's mod.
    requirements = () if args.appearance_handshake else ("openysm_showcase_core",) if compile_sides else None
    # CFS includes mods that require the normal dedicated lifecycle. Run the
    # same fixture assertions without replacing the server with GameTestServer.
    regular_dedicated = (bool(cfs) and not args.release_smoke) or bool(args.crowd_bench) or args.lod_player_smoke
    if args.free_camera_smoke and "tweakeroo" not in cfs["client"]:
        raise RuntimeError("The CFS free camera smoke requires Tweakeroo")
    if args.item_atlas:
        for dependency in ("inventory_particles", "touhoulittlemaid-liequan"):
            if dependency not in cfs["client"]:
                raise RuntimeError(f"The modded item atlas check requires {dependency}")
            print(f"{dependency} SHA-256: {hashlib.sha256(cfs['client'][dependency].read_bytes()).hexdigest()}", flush=True)
    fixture = build_fixture(javac, work, client, mod, api, gametest, mode, maid_mods, compile_sides, requirements,
                            regular_dedicated=regular_dedicated, maid_storage_probe=args.maid_storage_probe,
                            free_camera_smoke=args.free_camera_smoke, carpet=bool(args.carpet_mod),
                            carpet_disconnect=args.carpet_disconnect, remote_pose=args.remote_pose)
    if args.restart_looks:
        if not compile_sides:
            raise RuntimeError("--restart-looks requires split JARs")
        from restart_looks import run_restart
        run_restart(args, work, client, server, java_options, env, main_class, natives, assets, asset_index,
                    mod, server_mod, fixture, api, gametest, javac)
        return
    if args.release_smoke:
        if not compile_sides:
            raise RuntimeError("--release-smoke requires split client and server JARs")
        run_release_smoke(args, work, client, server, java_options, env, main_class, natives, assets, asset_index,
                          mod, server_mod, fixture, client_extras, server_extras, server_config,
                          javac, seed_core)
        return
    if args.first_person:
        from first_person import make_rig
        directory = work / "Hands"
        hand_mods = [mod, api, fixture]
        if args.limit_catch_up:
            java_options.append("-Dshowcase.test.boundCatchUp=true")
        if args.hmi_mod:
            hmi = work / "hold-my-items.jar"
            shutil.copyfile(args.hmi_mod.resolve(strict=True), hmi)
            hand_mods.append(hmi)
            java_options.append("-Dshowcase.test.hmi=true")
        setup_instance(directory, hand_mods)
        make_rig(directory)
        (directory / "options.txt").write_text("renderDistance:4\nsimulationDistance:5\npauseOnLostFocus:false\n"
                                               "maxFps:60\nsoundCategory_master:0.0\n")
        signals = work / "signals"
        signals.mkdir()
        with ExitStack() as stack:
            env["DISPLAY"] = start_display(stack, args.xvfb, work, env)
            options = [*java_options, "-Xmx1536m", f"-Duser.home={directory / 'home'}", f"-Djava.io.tmpdir={directory}",
                       f"-Dorg.lwjgl.librarypath={natives}", f"-Dshowcase.test.signals={signals}",
                       "-cp", classpath(client), main_class["client"], "--username", "HandProbe",
                       "--uuid", "12345678123456781234567812345678", "--assetIndex", asset_index,
                       "--assetsDir", str(assets), "--graphicsBackend", "opengl", "--width", "480", "--height", "300"]
            process = start(stack, options, directory, work / "Hands.log", env)
            code = process.wait(timeout=args.timeout)
            report = (signals / "hands-report").read_text() if (signals / "hands-report").exists() else ""
            print(report, flush=True)
            if code or not report.endswith("PASS\n") or not report.startswith("native" if args.native else "fallback"):
                raise RuntimeError("First-person probe failed or did not render every required transition")
            (work / "scenario.txt").write_text(report)
        return
    if args.lan_split:
        if not compile_sides:
            raise RuntimeError("--lan-split requires split client and server JARs")
        run_lan_split(args, work, client, java_options, env, main_class["client"], api, natives, assets, asset_index,
                      mod, server_mod, fixture)
        return
    old_fixture = old_mod = None
    if args.old_peer:
        old_mod = copy_historical_jar(args.old_peer, work)
        with zipfile.ZipFile(old_mod) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata.get("version") != "2.6.6.6+mc26.2.showcase.2":
            raise RuntimeError("--old-peer requires the historical showcase .2 JAR")
        old_fixture = build_fixture(javac, work, client, old_mod, api, gametest, "old-peer")
    serv_dir = work / "server"
    setup_instance(serv_dir, [server_mod, gametest, fixture, *server_extras], server_config)
    if args.experience:
        legacy = serv_dir / "config/openysm_showcase/custom"
        legacy.mkdir(parents=True, exist_ok=True)
        (legacy / "split-migration-sentinel.txt").write_text("server", encoding="utf8")
        legacy_world = serv_dir / "world/openysm_showcase"
        (legacy_world / "saved-looks").mkdir(parents=True, exist_ok=True)
        (legacy_world / "server-scope").write_text("11111111-1111-4111-8111-111111111111", encoding="ascii")
        (legacy_world / "saved-looks/old-record.json").write_text('{"name":"legacy-only"}', encoding="utf8")
    roles = scenario_roles(args)
    client_dirs = {role: work / role for role in roles}
    max_fps = 260 if args.crowd_bench else 20 if args.stress_rounds else 30
    paired_mods = []
    if args.maid_libjf:
        source = args.maid_libjf.resolve(strict=True)
        with zipfile.ZipFile(source) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata.get("id") != "libjf" or metadata.get("version") != "26.2.2":
            raise RuntimeError("--maid-libjf expects LibJF 26.2.2")
        paired_mods.append(shutil.copyfile(source, work / "libjf-26.2.2.jar"))
    for role, directory in client_dirs.items():
        if args.old_peer and role == "ViewerA":
            setup_instance(directory, [old_mod, api, old_fixture])
        else:
            paired = paired_mods if role == "Publisher" else []
            setup_instance(directory, [mod, fixture, *client_extras, *paired])
        if args.experience:
            legacy = directory / "config/openysm_showcase/custom"
            legacy.mkdir(parents=True, exist_ok=True)
            (legacy / "split-migration-sentinel.txt").write_text(role, encoding="utf8")
        view_distance = 6 if args.maid_model and role == "ViewerA" else 3
        (directory / "options.txt").write_text(f"renderDistance:{view_distance}\nsimulationDistance:5\n"
                                               f"pauseOnLostFocus:false\nenableVsync:false\nmaxFps:{max_fps}\n"
                                               "soundCategory_master:0.0\n"
                                               + ("guiScale:1\n" if maid or args.experience or args.lod_player_smoke or restart_policy or args.default_mode or args.actions and role == "ViewerA" else ""))
        if args.bind_smoke and role == "ViewerB":
            with (directory / "options.txt").open("a", encoding="utf-8") as settings:
                settings.write("version:4903\nonboardAccessibility:false\n")  # Minecraft 26.2 saved profile.
                for action, key in (("lock_roulette", "f6"), ("debug_animation", "f7"), ("open_extra_player_render", "f8")):
                    settings.write(f"key_key.openysm_showcase.{action}.desc:key.keyboard.{key}\n")

    imported_id = "showcase-fixture.ysm"
    action_id = "showcase-fixture"
    # The fixture import should leave the checked-out test sources untouched.
    sys.dont_write_bytecode = True
    legacy_hashes = {}
    if args.experience or args.actions:
        for path, data in (
            (client_dirs["Publisher"] / "config/openysm_showcase-client.toml", b"[general]\nSoundVolume = 17\n"),
            (serv_dir / "config/openysm_showcase-server.toml", b"[showcase]\nMaxUploadMB = 1.0\n"),
        ):
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            legacy_hashes[path.name] = hashlib.sha256(data).hexdigest()

    if not args.bind_smoke:
        from scenario import (make_model, run_scenario, run_old_peer_scenario, run_actions_scenario,
                              run_experience, run_local_model)
        sound = None
        if maid and not args.maid_item_smoke and not args.crowd_bench or args.actions and not args.action_source:
            asset = "minecraft/sounds/random/pop.ogg"
            index = json.loads((assets / "indexes" / f"{asset_index}.json").read_text())
            digest = index["objects"][asset]["hash"]
            sound = (assets / "objects" / digest[:2] / digest).read_bytes()
            if hashlib.sha1(sound).hexdigest() != digest:
                raise RuntimeError(f"Invalid cached audio asset {asset}")
        if args.crowd_real_look:
            from real_crowd import stage_real
            crowd_subjects = stage_real(serv_dir, client_dirs["ViewerA"], args.crowd_real_look)
        elif args.crowd_bench:
            from crowd_bench import stage_crowd
            crowd_subjects = stage_crowd(serv_dir, client_dirs["ViewerA"], args.crowd_bench,
                                         args.crowd_verify_motion, args.crowd_texture_size, args.crowd_mesh_details)
        elif args.lod_player_smoke:
            from lod_player import stage_player_lod
            stage_player_lod(serv_dir, client_dirs["ViewerA"])
        elif args.maid_storage_probe:
            make_model(serv_dir, name="cfs-resurrection", size=32,
                       storage="openysm_showcase_server", source_dir="public-models")
        elif args.maid_resurrection:
            make_model(serv_dir, name="cfs-resurrection", size=32,
                       storage="openysm_showcase_server", source_dir="public-models")
            maid_subjects = [uuid.uuid4() for _ in range(2 if args.maid_crash_recovery else 7)]
            from scenario import seed_saved_looks
            records = seed_saved_looks(serv_dir)
            for subject in maid_subjects:
                (records / f"maid-{subject}.json").write_text(json.dumps({
                    "model": "cfs-resurrection", "texture": "surface", "maidMode": "PUBLIC",
                }), encoding="utf-8")
        elif args.maid_item_smoke:
            pass  # No model source or packed body is needed for a vanilla inventory packet.
        elif args.action_source:
            source = args.action_source.resolve(strict=True)
            action_id += source.suffix
            for instance, storage, source_dir in ((client_dirs["Publisher"], "openysm_showcase_client/models", "custom"), (serv_dir, "openysm_showcase_server", "public-models")):
                model_dir = instance / "config" / storage / source_dir
                model_dir.mkdir(parents=True)
                shutil.copyfile(source, model_dir / action_id)
        elif maid and args.maid_model:
            source = args.maid_model.resolve(strict=True)
            if not source.is_file(): raise RuntimeError("Expected a regular .ysm model file")
            custom = client_dirs["Publisher"] / "config/openysm_showcase_client/models/custom"
            custom.mkdir(parents=True)
            supplied = custom / "reported-maid.ysm"
            shutil.copyfile(source, supplied)
            print(f"Reported maid source SHA-256: {hashlib.sha256(supplied.read_bytes()).hexdigest()}", flush=True)
        elif maid:
            from scenario import make_maid_models
            make_maid_models(client_dirs["Publisher"], sound)
            # Large enough to exercise the deferred decode after the LOOK download barrier is released.
            make_model(client_dirs["Publisher"], name="maid-cutover", size=1024, seed=1210, opaque_texture=True)
            legacy = client_dirs["Publisher"] / "config/openysm_showcase"
            legacy.mkdir(parents=True, exist_ok=True)
            custom = client_dirs["Publisher"] / "config/openysm_showcase_client/models/custom"
            folder = custom / "maid-a"
            assert folder.resolve(strict=True) == work / "Publisher/config/openysm_showcase_client/models/custom/maid-a"
            source = custom / "maid-a.ysm"
            subprocess.run([*java_options, "-cp", classpath([*client, mod, *client_fixture_core, fixture]),
                            "org.openysm.showcase.publication.test.PackedModelFixture", str(folder), str(source)],
                           cwd=work, env=env, check=True)
            shutil.rmtree(folder)
            (legacy / "cache/local-picker").mkdir(parents=True)
            (legacy / "cache/local-picker/key").write_bytes(bytes(range(56)))
            (legacy / "client_selection.json").write_text(json.dumps({"model_id": "default", "texture_id": "default"}))
            (legacy / "legacy-model-note.txt").write_bytes(b"fixture user file\n")
        elif args.experience:
            make_model(client_dirs["Publisher"], with_action=True, size=1152, alternate_texture=True, cutover_attachments=True)
            make_model(client_dirs["Publisher"], name="replacement-fixture", size=1024, seed=1208, opaque_texture=True)
            make_model(client_dirs["ViewerA"], name="private-fixture", size=32, alternate_texture=True)
            make_model(serv_dir, name="directory-fixture", size=32, alternate_texture=True, storage="openysm_showcase_server", source_dir="public-models")
            make_model(serv_dir, name="server-private-fixture", size=32, storage="openysm_showcase", source_dir="custom")
            make_model(serv_dir, name="server-built-fixture", size=32, storage="openysm_showcase", source_dir="built")
            make_model(serv_dir, name="server-auth-fixture", size=32, storage="openysm_showcase_server", source_dir="authorized-models")
            make_model(client_dirs["Publisher"], name="retired-client-fixture", size=32, source_dir="authorized")
        elif args.local_model:
            source = args.local_model.resolve(strict=True)
            custom = client_dirs["Publisher"] / "config/openysm_showcase_client/models/custom"
            custom.mkdir(parents=True)
            if source.is_dir():
                imported_id = "showcase-fixture"
                if any(path.is_symlink() for path in source.rglob("*")):
                    raise RuntimeError("The test folder must contain only its own model assets")
                shutil.copytree(source, custom / imported_id)
            else:
                suffix = args.local_model.suffix
                if not source.is_file() or suffix.lower() not in (".ysm", ".mxc", ".zip", ".7z"):
                    raise RuntimeError("Expected a model directory, .ysm, .mxc, .zip or .7z")
                imported_id = "showcase-fixture" + (suffix if suffix.lower() in (".ysm", ".mxc") else "")
                shutil.copyfile(source, custom / ("showcase-fixture" + suffix))
            imported_id = args.model_id or imported_id
        elif args.staged_upload:
            make_model(client_dirs["Publisher"], size=1152)
        elif args.stress_rounds:
            for index, role in enumerate(STRESS_PUBLISHERS):
                make_model(client_dirs[role], size=512, seed=1206 + index)
                make_model(client_dirs[role], name="showcase-shared", size=384, seed=1205)
        elif not args.appearance_handshake:
            # A handshake only needs a connection. Its single-client probe has no publisher.
            for role in ("Publisher", "ViewerB"):
                make_model(client_dirs[role], with_action=args.actions, sound=sound if role == "Publisher" else None,
                           storage="openysm_showcase_client")
        if restart_policy or args.default_mode:
            make_model(client_dirs["ViewerA"])
        if args.default_mode:
            make_model(serv_dir, name="directory-fixture", size=32, storage="openysm_showcase_server", source_dir="public-models")
        if args.player_cache:
            for role in ("Publisher", "ViewerB"):
                make_model(client_dirs[role], name="showcase-shared", seed=1208)
        if args.actions:
            make_model(client_dirs["ViewerA"], name="settings-fixture", size=32, alternate_texture=True)
        if args.actions and not args.action_source:
            make_model(serv_dir, storage="openysm_showcase_server", source_dir="public-models")
        if args.old_peer:
            make_model(serv_dir, name="showcase-directory", storage="openysm_showcase_server", source_dir="public-models")
            make_model(serv_dir, name="old-data-model", storage="yes_steve_model")
            make_model(client_dirs["ViewerB"], name="old-data-model", storage="yes_steve_model")

    sentinels = {}
    if args.old_peer:
        # Only synthetic files in this run directory; compare entire old trees after shutdown.
        for directory in (serv_dir, client_dirs["ViewerB"]):
            config = directory / "config"
            for name in ("yes_steve_model-client.toml", "yes_steve_model-common.toml"):
                sentinel = config / name
                sentinel.write_text("# independently installed OpenYSM sentinel\n")
                sentinels[sentinel] = sentinel.read_bytes()
            for file in (config / "yes_steve_model").rglob("*"):
                if file.is_file():
                    sentinels[file] = file.read_bytes()
        sentinel = serv_dir / "world/yes_steve_model/session-old/pack-old.part"
        sentinel.parent.mkdir(parents=True)
        sentinel.write_bytes(b"historical publication directory sentinel\x00")
        sentinels[sentinel] = sentinel.read_bytes()

    def java_for(directory, signals, port):
        return [*java_options, f"-Duser.home={directory / 'home'}", f"-Djava.io.tmpdir={directory}",
                f"-Dshowcase.test.signals={signals}", f"-Dshowcase.test.port={port}",
                f"-Dshowcase.test.roles={','.join(roles)}", f"-Dshowcase.test.actionModel={action_id}",
                f"-Dshowcase.test.experience={str(args.experience).lower()}",
                f"-Dshowcase.test.wideMaidTracking={str(bool(args.maid_model)).lower()}",
                 f"-Dshowcase.test.modelMotion={str(args.model_motion).lower()}",
                 f"-Dshowcase.test.crowdMotion={str(args.crowd_verify_motion).lower()}",
                f"-Dshowcase.test.crowdPolicy={str(args.crowd_verify_policy or bool(args.crowd_real_look)).lower()}",
                f"-Dshowcase.test.crowdReal={str(bool(args.crowd_real_look)).lower()}",
                f"-Dshowcase.test.crowdTextureSize={args.crowd_texture_size}",
                f"-Dshowcase.test.crowdWorkerRetry={str(args.crowd_test_worker_retry).lower()}",
                f"-Dshowcase.test.crowdMeshDetails={args.crowd_mesh_details}",
                f"-Dshowcase.test.crowdReducedGeometry={str(args.crowd_bench == 'geometry').lower()}",
                f"-Dshowcase.test.lodPlayer={str(args.lod_player_smoke).lower()}"]

    with ExitStack() as stack:
        def stop_regular_server(process):
            if process.poll() is None:
                process.stdin.write(b"stop\n")
                process.stdin.flush()
                process.wait(timeout=args.timeout)

        def boot_server(signals, port, suffix="", initial_roles=roles):
            signals.mkdir()
            if regular_dedicated:
                (serv_dir / "eula.txt").write_text("eula=true\n")
                (serv_dir / "server.properties").write_text(
                    f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nmax-players={len(roles)}\n"
                    "enforce-secure-profile=false\nwhite-list=false\nenforce-whitelist=false\n"
                    "allow-flight=true\nenable-rcon=false\nenable-query=false\nlevel-type=minecraft:flat\n"
                    "level-seed=249670925\ngenerate-structures=false\nview-distance=6\nsimulation-distance=5\n"
                    "pause-when-empty-seconds=0\n")
                mode_options = ["-Dshowcase.test.regularDedicated=true",
                                f"-Dshowcase.test.maidStorage={str(args.maid_storage_probe).lower()}"]
            else:
                mode_options = [*(["-Dfabric-api.gametest.filter=openysm-showcase-test:*"] if maid else []),
                                "-Dfabric-api.gametest", "-Dfabric-api.gametest.disableControl=true",
                                f"-Dfabric-api.gametest.report-file={work / f'gametest{suffix}.xml'}"]
            process = start(stack, [*java_for(serv_dir, signals, port), "-Xms256m", "-Xmx2g",
                                 f"-Dshowcase.test.initialRoles={','.join(initial_roles)}",
                                 f"-Dshowcase.test.uploadPolicy={str(restart_policy).lower()}",
                                 *mode_options,
                                 "-cp", classpath(server), main_class["server"], "nogui"],
                         serv_dir, work / f"server{suffix}.log", env,
                            stdin=subprocess.PIPE if regular_dedicated else subprocess.DEVNULL)
            if regular_dedicated:
                def stop_on_failure():
                    try:
                        stop_regular_server(process)
                    except (OSError, subprocess.TimeoutExpired):
                        pass  # ExitStack then terminates any remaining server process.
                stack.callback(stop_on_failure)
            return process

        def finish_server(server_process, signals):
            marker(signals, "done")
            if regular_dedicated:
                wait_for("dedicated fixture passed", (signals / "passed").is_file,
                         [("Server", server_process)], args.timeout)
                suffix = signals.name.removeprefix("signals")
                log = work / f"server{suffix}.log"
                with log.open("rb") as output:
                    output.seek(0, os.SEEK_END)
                    stop_regular_server(server_process)
                    shutdown = output.read().decode(errors="replace")
                if server_process.returncode or not saved_on_shutdown(shutdown):
                    raise RuntimeError("The CFS dedicated server did not stop and save normally")
            elif server_process.wait(timeout=args.timeout) != 0 or not (signals / "passed").is_file():
                raise RuntimeError("Fabric GameTest did not pass")

        def join_clients(signals, watch, joining=roles):
            wait_for(f"{len(joining)} loopback clients in play", lambda: all((signals / f"joined-{role}").is_file() for role in joining)
                     and (signals / "server-joined").is_file(), watch, args.timeout)
            print(f"{len(joining)} Fabric clients joined via real TCP loopback.", flush=True)
            if args.native:
                for role in joining:
                    if (signals / f"renderer-{role}").read_text() != "native":
                        raise RuntimeError(f"{role} did not load the packaged OpenYSM native library")
                print("All clients loaded the packaged OpenYSM native library.", flush=True)

        signals = work / "signals"
        port = available_port()
        initial_roles = roles[:1] if args.single_client and args.maid_item_smoke else roles[:2] if maid else roles
        server_process = boot_server(signals, port, initial_roles=initial_roles)
        if legacy_hashes:
            (signals / "legacy-config-hashes.json").write_text(json.dumps(legacy_hashes, sort_keys=True), encoding="ascii")
        watch = [("Server", server_process)]
        wait_for("loopback listener", (signals / "server-ready").is_file, watch, args.timeout)
        env = {**env, "DISPLAY": start_display(stack, args.xvfb, work, env)}

        def boot_client(role, suffix=""):
            directory = client_dirs[role]
            handshake_options = (["-Dshowcase.test.delayHello=true"]
                                 if args.appearance_handshake == "late-policy" and role == "ViewerA" else [])
            if args.appearance_handshake in ("older-server", "newer-server"):
                handshake_options.append("-Dshowcase.test.stage=unmatched")
            if args.appearance_handshake == "reload-directory" and role == "ViewerA":
                handshake_options.append("-Dshowcase.test.reloadDirectory=true")
            return start(stack, [*java_for(directory, signals, port), *handshake_options, "-Xms256m", "-Xmx1536m",
                                 f"-Dorg.lwjgl.librarypath={natives}",
                                 f"-Dshowcase.test.role={role}", f"-Dshowcase.test.model={imported_id}",
                                 f"-Dshowcase.test.verifyBindings={str(args.bind_smoke).lower()}",
                                 "-cp", classpath(client),
                                 main_class["client"], "--assetIndex", asset_index, "--assetsDir", str(assets),
                                 "--username", role, "--graphicsBackend", "opengl", "--width", "640",
                                 "--height", "480", "--quickPlayMultiplayer", f"127.0.0.1:{port}"],
                         directory, work / f"{role}{suffix}.log", env)

        for role in initial_roles:
            watch.append((role, boot_client(role)))

        def restart(role, check_disconnected=None, suffix="-reconnect"):
            index = next(i for i, (name, _) in enumerate(watch) if name == role)
            _, process = watch.pop(index)
            terminate(process)
            wait_for(f"{role} disconnect", lambda: role not in (signals / "server-presence").read_text().split(),
                     watch, args.timeout)
            if check_disconnected is not None:
                check_disconnected()
            for name in (f"action-{role}", f"applied-{role}", f"joined-{role}", f"state-{role}"):
                (signals / name).unlink(missing_ok=True)
            watch.insert(index, (role, boot_client(role, suffix)))
            wait_for(f"{role} reconnect", (signals / f"joined-{role}").is_file, watch, args.timeout)

        def drain_maid_players():
            # Let player removal settle before world shutdown; CFS chunk tracking can otherwise fail during stop.
            for role, _ in watch[1:]:
                server_process.stdin.write(f"kick {role} Showcase-stop-fixture\n".encode())
            server_process.stdin.flush()
            presence = signals / "server-presence"
            wait_for("CFS players leave before save", lambda: presence.is_file() and not presence.read_bytes(),
                     [("Server", server_process)], args.timeout)

        reboots = 0

        def reboot(while_stopped=None, joining=tuple(role for role in roles if role != "Publisher"), *, abrupt=False):
            nonlocal signals, server_process, watch, reboots
            if not abrupt:
                finish_server(server_process, signals)
            elif server_process.returncode != 73:
                raise RuntimeError("Expected the isolated maid fixture to halt before reboot")
            for _, process in watch[1:]:
                terminate(process)
            # Keep the dedicated world, config and mod artifacts. Replace only the run signals and JVMs.
            if while_stopped is not None:
                while_stopped()
            reboots += 1
            suffix = "-restarted" if reboots == 1 else f"-restarted-{reboots}"
            signals = work / ("signals" + suffix)
            server_process = boot_server(signals, port, suffix, initial_roles=joining)
            watch = [("Server", server_process)]
            wait_for("restarted loopback listener", (signals / "server-ready").is_file, watch, args.timeout)
            for role in joining:
                watch.append((role, boot_client(role, suffix)))
            join_clients(signals, watch, joining)
            return signals, watch

        join_clients(signals, watch, initial_roles)
        if args.bind_smoke:
            for role in roles:
                proof = (signals / f"key-bindings-{role}").read_text()
                if not proof.startswith("true "):
                    raise RuntimeError(f"Unexpected key defaults or saved bindings for {role}: {proof}")
                print(f"{role} key bindings: {proof.removeprefix('true ')}.", flush=True)
            for action in ("stage", "op", "near", "deop"):
                marker(signals, "server-action", action)
                acknowledgement = signals / "server-applied"
                wait_for(f"test-world setup {action}",
                         lambda: acknowledgement.is_file() and acknowledgement.read_text() == action,
                         watch, args.timeout)
        elif args.appearance_handshake:
            def handshake(role):
                report = signals / f"handshake-{role}"
                return report.read_text().split() if report.is_file() else []

            if args.appearance_handshake == "reload-directory":
                wait_for("first directory reply", (signals / "directory-held").is_file, watch, args.timeout)
                make_model(serv_dir, name="reload-fixture", size=32,
                           storage="openysm_showcase_server", source_dir="public-models")
                marker(signals, "server-action", "catalog-reload")
                wait_for("old reply after replacement offer", (signals / "directory-released").is_file, watch, args.timeout)
                print("Reloaded while the first directory reply was held. Released it after the second offer.", flush=True)
                applied = signals / "directory-applied"
                wait_for("new directory on the original connection", applied.is_file, watch, min(args.timeout, 90))
                if applied.read_text() != "1 2" or handshake("ViewerA")[:1] != ["ready"]:
                    raise RuntimeError("Expected two directory replies, one connection and an active appearance policy")
                print("Ignored the obsolete reply and accepted a new catalog without reconnect.", flush=True)
                root = serv_dir / "config/openysm_showcase_server/public-models"
                for index in range(3):
                    folder = root / f"volume-{index}"
                    folder.mkdir()
                    (folder / "ysm-pack.json").write_text(json.dumps({
                        "name": folder.name, "description": "x" * 24_998 + f"-{index}"
                    }), encoding="utf-8")
                marker(signals, "server-action", "catalog-reload expand")
                expanded = signals / "directory-expanded"
                wait_for("fragmented directory and on-demand model", expanded.is_file, watch, min(args.timeout, 150))
                if expanded.read_text() != "1 3 3":
                    raise RuntimeError(f"Wrong connection, reply or fragment count: {expanded.read_text()}")
                print("Three directory fragments reassembled. Loaded the new model on demand.", flush=True)
                held = work / "unavailable-public-models"
                root.rename(held)
                try:
                    marker(signals, "server-action", "catalog-expect-failure")
                    retained = signals / "directory-retained"
                    wait_for("old model during failed reload", retained.is_file, watch, min(args.timeout, 90))
                    if retained.read_text() != "1 3 true" or (signals / "directory-refused").read_text() != "preserved":
                        raise RuntimeError("Failed reload discarded a working directory")
                finally:
                    held.rename(root)
                print("Unavailable source left the current directory, pack descriptions and loaded model intact.", flush=True)
                for index in range(3):
                    folder = root / f"volume-{index}"
                    (folder / "ysm-pack.json").unlink()
                    folder.rmdir()
                (root / "reload-fixture").rename(root / "replacement-fixture")
                marker(signals, "server-action", "catalog-reload reduce")
                reduced = signals / "directory-reduced"
                wait_for("superseded model and pack metadata removed", reduced.is_file, watch, min(args.timeout, 90))
                if reduced.read_text() != "1 4" or handshake("ViewerA") != ["ready", "1", "true", "1"]:
                    raise RuntimeError("Changed connection or lost public mode while shrinking the directory")
                message = "Removed the previous model and all three pack descriptions. One connection, four replies."
            elif args.appearance_handshake in ("older-server", "newer-server"):
                status = "appearance_channel_missing" if args.appearance_handshake == "older-server" else "appearance_server_newer"
                wait_for(f"{status} with no Hello and Public disabled", lambda: all(
                    handshake(role) == [status, "0", "false", "1"] for role in roles), watch, args.timeout)
                wait_for("100 PLAY ticks without Showcase channels", lambda: all(
                    (signals / f"no-service-{role}").is_file() for role in roles), watch, args.timeout)
                for role in roles:
                    if (handshake(role) != [status, "0", "false", "1"]
                            or "UNEXPECTED SHOWCASE TRAFFIC" in (work / f"{role}.log").read_text(errors="replace")):
                        raise AssertionError(f"{role} activated Showcase below the compatibility floor")
                message = f"{status} for {', '.join(roles)}. Public disabled. 100 PLAY ticks without Showcase traffic."
            else:
                wait_for("pending delayed player", lambda:
                         (args.single_client or handshake("Publisher")[:1] == ["ready"])
                         and handshake("ViewerA") == ["appearance_no_reply", "4", "false", "1"], watch, args.timeout)
                marker(signals, "release-appearance-handshake")
                wait_for("retry receives the policy and enables Public in the existing connection", lambda:
                         handshake("ViewerA") == ["ready", "5", "true", "1"], watch, args.timeout)
                message = "After four unanswered attempts, the fifth Hello enabled the Public button on the same connection."
            (work / "scenario.txt").write_text(message + "\n", encoding="utf-8")
            print(message, flush=True)
        elif args.old_peer:
            run_old_peer_scenario(args, work, signals, watch, marker, wait_for)
        elif args.crowd_real_look:
            from real_crowd import run_real
            run_real(args, work, signals, watch, marker, wait_for, crowd_subjects)
        elif args.crowd_bench:
            from crowd_bench import run_crowd
            run_crowd(args, work, signals, watch, marker, wait_for, crowd_subjects)
        elif args.lod_player_smoke:
            from lod_player import run_player_lod
            run_player_lod(args, work, signals, watch, marker, wait_for)
        elif args.actions:
            run_actions_scenario(args, work, signals, watch, restart, marker, wait_for, action_id, available_port)
        elif args.experience:
            run_experience(args, work, signals, watch, restart, marker, wait_for)
        elif maid:
            from scenario import run_maid
            def join_late_viewer():
                role = roles[2]
                watch.append((role, boot_client(role, "-late")))
                join_clients(signals, watch, (role,))

            def reboot_maid_peers():
                return reboot(joining=tuple(role for role, _ in watch[1:]))

            run_maid(args, work, signals, watch, reboot_maid_peers, restart, join_late_viewer, marker, wait_for)
            if args.maid_resurrection:
                operation = "maid-crash" if args.maid_crash_recovery else "maid-resurrection"
                marker(signals, "server-action", operation + " " + " ".join(map(str, maid_subjects)))
                if args.maid_crash_recovery:
                    server_process.wait(timeout=args.timeout)
                    if server_process.returncode != 73:
                        raise RuntimeError(f"Isolated crash fixture did not halt as planned: {server_process.returncode}")
                    pairs = (signals / "maid-crash-pairs").read_text(encoding="utf-8")
                    reboot(joining=initial_roles, abrupt=True)
                    marker(signals, "server-action", "maid-crash-check " + pairs)
                    report = signals / "maid-crash-restart"
                else:
                    report = signals / "maid-resurrection"
                wait_for("native death-film altar resurrection assertions", report.is_file, watch, args.timeout)
                proof = report.read_text(encoding="utf-8")
                if not args.maid_crash_recovery:
                    source, target = map(uuid.UUID, (signals / "maid-dimension-pending").read_text().split())
                    old_record = records / f"maid-{source}.json"
                    new_record = records / f"maid-{target}.json"
                    if old_record != new_record:
                        raise RuntimeError("Liequan changed the film UUID during the dimension retry")
                    wait_for("regular tick rebind after dimension transfer",
                             lambda: new_record.is_file() and "maidDeath" not in json.loads(new_record.read_text(encoding="utf-8")),
                             watch, args.timeout)
                    rebound = json.loads(new_record.read_text(encoding="utf-8"))
                    if (rebound.get("model") != "cfs-resurrection" or rebound.get("texture") != "surface"
                            or "maidDeath" in rebound):
                        raise RuntimeError("The dimension retry did not preserve the original saved appearance")
                    proof += f"DIMENSION REBIND: {source} -> {target}; regular tick restored the look before stop.\n"
                with (work / "scenario.txt").open("a", encoding="utf-8") as scenario_report:
                    scenario_report.write(proof)
                print(proof, end="", flush=True)
            elif args.maid_storage_probe:
                marker(signals, "server-action", "maid-storage-prepare")
                prepared = signals / "maid-storage-prepared"
                wait_for("native slab and photo capture and release", prepared.is_file, watch, args.timeout)
                ids = prepared.read_text(encoding="utf-8")
                for attempt in (1, 2):
                    writer = uuid.UUID((signals / "maid-storage-writer").read_text(encoding="utf-8"))
                    drain_maid_players()
                    reboot(joining=initial_roles)
                    marker(signals, "server-action", f"maid-storage-check {ids} {writer}")
                    report = signals / "maid-storage-report"
                    wait_for(f"storage markers after normal restart {attempt}", report.is_file, watch, args.timeout)
                    proof = report.read_text(encoding="utf-8")
                    with (work / "scenario.txt").open("a", encoding="utf-8") as scenario_report:
                        scenario_report.write(proof)
                    print(proof, end="", flush=True)
        elif args.local_model or args.staged_upload:
            run_local_model(args, work, signals, watch, marker, wait_for)
        elif restart_policy or args.default_mode:
            from scenario import run_default_mode, run_restart_policy

            def rejoin_publisher():
                watch.append(("Publisher", boot_client("Publisher", "-restarted")))
                join_clients(signals, watch)

            run_policy_scenario = run_default_mode if args.default_mode else run_restart_policy
            run_policy_scenario(args, work, signals, watch, reboot, rejoin_publisher, restart, marker, wait_for)
        elif args.stress_rounds:
            from stress import run_stress
            run_stress(args.stress_rounds, STRESS_PUBLISHERS, work, signals, watch, restart, marker, wait_for, args.timeout)
        else:
            run_scenario(args, work, signals, watch, restart, marker, wait_for)
        if args.maid_resurrection or args.maid_storage_probe:
            drain_maid_players()
        if args.maid_resurrection and not args.maid_crash_recovery:
            records = serv_dir / "world/openysm_showcase_server/saved-looks"
            pending = [maid_subjects[0], *maid_subjects[3:]]
            for subject in pending:
                path = records / f"maid-{subject}.json"
                if json.loads(path.read_text(encoding="utf-8")).get("maidDeath", {}).get("subject") != str(subject):
                    raise RuntimeError("Maid look must still be pending before the real stop callback")
        finish_server(server_process, signals)
        if args.maid_resurrection and not args.maid_crash_recovery:
            for subject in pending:
                path = records / f"maid-{subject}.json"
                persisted = json.loads(path.read_text(encoding="utf-8"))
                if persisted.get("model") != "cfs-resurrection" or persisted.get("texture") != "surface" or "maidDeath" in persisted:
                    raise RuntimeError("Shutdown did not atomically rebind every queued maid appearance")
            message = f"SHUTDOWN REBIND: {len(pending)} original UUIDs, all pending appearances committed by the real stop callback.\n"
            with (work / "scenario.txt").open("a", encoding="utf-8") as scenario_report:
                scenario_report.write(message)
            print(message, end="", flush=True)
        if sentinels:
            for _, process in watch[1:]:
                terminate(process)
            for sentinel, original in sentinels.items():
                if not sentinel.is_file() or sentinel.read_bytes() != original:
                    raise RuntimeError(f"Historical data changed: {sentinel}")
            print(f"All {len(sentinels)} historical data sentinels survived unchanged.", flush=True)


def check_crash_reports(work):
    # A client may crash after the final signal, or while a fixture is restarting.
    # Check every JVM generation after teardown, before claiming a successful round.
    crashes = sorted(path.relative_to(work) for path in work.glob("*/crash-reports/crash-*.txt"))
    if crashes:
        raise RuntimeError(f"Unexpected Minecraft crash reports: {crashes}")


if __name__ == "__main__":
    try:
        main()
    except subprocess.TimeoutExpired as error:
        # A Java classpath is long and can obscure the failing process in diagnostics.
        sys.exit(f"Showcase harness: {error.cmd[-2:]} did not exit within {error.timeout}s")
    except (RuntimeError, OSError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        sys.exit(f"Showcase harness: {error}")
