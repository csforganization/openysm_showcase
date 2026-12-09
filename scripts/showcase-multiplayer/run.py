#!/usr/bin/env python3
"""Run supplied OpenYSM jar on cached Fabric 26.2 with isolated TCP clients."""

import argparse
from contextlib import ExitStack
import hashlib
import json
import os
from pathlib import Path
import platform
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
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


def launch_inputs(home, work, versions=(LOADER, API, GAMETEST)):
    loader_version, api_version, gametest_version = versions
    loom = home / "caches/fabric-loom"
    cache = home / "caches/modules-2/files-2.1"
    minecraft = loom / MC
    version = json.loads((minecraft / "mojang_minecraft_info.json").read_text())
    loader = artifact(cache, f"net.fabricmc:fabric-loader:{loader_version}")
    api = artifact(cache, f"net.fabricmc.fabric-api:fabric-api:{api_version}")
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


def build_fixture(javac, work, client, mod, api, gametest, mode, maid_mods=()):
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
    if mode != "maid":
        files = [file for file in files if not file.name.startswith("Maid")]
    if mode == "old-peer":
        files.append(next((SOURCES / "java").rglob("Signals.java")))
    elif mode == "smoke":
        names = {"ShowcaseGameTest.java", "FixtureClient.java", "Signals.java", "GameTestServerMixin.java"}
        files = [file for file in files if file.name in names]
    result = subprocess.run([javac, "-proc:none", "--release", "25", "-encoding", "UTF-8",
                             "-classpath", classpath([*client, mod, gametest, *api_jars, *maid_mods]),
                             "-d", str(classes), *(str(path) for path in files)], cwd=work)
    if result.returncode:
        raise RuntimeError(f"Fixture javac exited with code {result.returncode}")
    fixture = work / f"showcase-test-{mode}.jar"
    metadata = json.loads((source / "resources/fabric.mod.json").read_text())
    mixin_name, = metadata["mixins"]
    mixins = json.loads((source / "resources" / mixin_name).read_text())
    if mode == "smoke":
        del mixins["client"]
        metadata["entrypoints"]["client"].pop()
    if mode == "maid":
        metadata["entrypoints"]["client"][-1] = "org.openysm.showcase.publication.test.MaidFixtureClient"
        mixins["client"].extend(("MaidShowcaseDrawMixin", "MaidNativeDrawMixin", "MaidPacketObservationMixin",
                                 "MaidKeyboardInvoker", "MaidPickingInvoker", "MaidPickerObservationMixin",
                                 "PackObservationMixin", "AudioObservationMixin"))
    if mode in ("actions", "experience", "restart-policy"):
        mixins["client"].append("ModelMenuTooltipAccessor")
    if mode == "actions":
        mixins["client"].extend(("ActionSeekMixin", "AnimationObservationMixin", "AudioObservationMixin"))
    if mode == "model-motion":
        mixins["client"].append("AnimationObservationMixin")
    if mode == "experience":
        mixins["client"].extend(("PackObservationMixin", "WorldAppearanceObservationMixin", "VanillaAppearanceObservationMixin", "FixtureSkinMixin"))
    if mode in ("experience", "restart-policy"):
        mixins["client"].append("AdminPreviewObservationMixin")
    with zipfile.ZipFile(fixture, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("fabric.mod.json", json.dumps(metadata))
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


def terminate(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=8)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def start(stack, command, directory, log, env, **kwargs):
    output = stack.enter_context(log.open("wb"))
    process = subprocess.Popen(command, cwd=directory, stdout=output, stderr=subprocess.STDOUT,
                               stdin=subprocess.DEVNULL, env=env, **kwargs)
    stack.callback(terminate, process)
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


def setup_instance(directory, mods):
    directory.mkdir()
    (directory / "home").mkdir()
    target = directory / "mods"
    target.mkdir()
    for mod in mods:
        (target / mod.name).symlink_to(mod)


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
            raise RuntimeError("Supply --maid-config-api PATH for Tsumugi's required Forge Config API Port JAR")
        dependency = candidates[0]
    mods = []
    for path, mod_id in ((source, "touhou_little_maid"), (dependency, "forgeconfigapiport")):
        path = path.resolve(strict=True)
        with zipfile.ZipFile(path) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata.get("id") != mod_id or (path == source and metadata.get("version") != "1.0.24+mc26.2"):
            raise RuntimeError(f"Unexpected mod ID or version in {path}")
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
    mode.add_argument("--appearance-handshake", choices=("late-policy", "older-server"),
                      help="Verify automatic retry on a late policy or the message for an older appearance channel.")
    mode.add_argument("--old-peer", type=Path, help="Run ViewerA with the historical .2 JAR and verify isolation.")
    mode.add_argument("--coinstall", type=Path, help="Require Fabric Loader to reject the supplied old JAR beside the standalone JAR.")
    mode.add_argument("--actions", action="store_true", help="Verify model playback, home permissions and reconnect appearance.")
    mode.add_argument("--experience", action="store_true",
                      help="Verify visual continuity during a staged reconnect and the OP inspection UI.")
    mode.add_argument("--local-model", type=Path, help="Test an explicitly supplied folder, .ysm, .mxc, .zip or .7z model in isolated clients.")
    mode.add_argument("--staged-upload", action="store_true", help="Exercise disk staging with a generated package larger than 4 MiB.")
    mode.add_argument("--stress-rounds", type=int, nargs="?", const=6, choices=range(2, 13), metavar="2..12",
                      help="Run six real clients with simultaneous model publication (default six rounds).")
    mode.add_argument("--default-mode", action="store_true", help="Verify the OP default mode, saved choices and restart.")
    mode.add_argument("--restart-policy", action="store_true",
                      help="Verify the upload cap across restart, restoration and management of a saved offline player.")
    mode.add_argument("--migrate-policy", action="store_true",
                      help="Seed a legacy upload policy and verify cap migration, restart and the saved-player roster.")
    mode.add_argument("--maid-mod", type=Path, metavar="PATH",
                      help="Verify real per-maid appearance with the Tsumugi 1.0.24+mc26.2 JAR.")
    parser.add_argument("--maid-model", type=Path, metavar="YSM", help="With --maid-mod, replay sitting and standing using a supplied .ysm in an isolated client.")
    parser.add_argument("--maid-config-api", type=Path, metavar="PATH",
                        help="Tsumugi's Forge Config API Port JAR (defaults to the sole matching sibling JAR).")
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
    if args.appearance_handshake == "older-server" and not args.server_mod:
        parser.error("--appearance-handshake older-server requires --server-mod with an older protocol")
    if args.maid_model and (not args.maid_mod or args.maid_model.suffix.lower() != ".ysm"):
        parser.error("--maid-model requires --maid-mod and a .ysm file")
    if args.maid_config_api and not args.maid_mod:
        parser.error("--maid-config-api requires --maid-mod")
    if args.action_source and (not args.actions or args.action_source.suffix.lower() != ".mxc"):
        parser.error("--action-source requires --actions and an MXC file")
    if args.bundled_models and not args.experience:
        parser.error("--bundled-models requires --experience")
    if args.picker_refresh and not args.experience:
        parser.error("--picker-refresh requires --experience")
    if args.model_motion and not args.local_model:
        parser.error("--model-motion requires --local-model")
    if args.motion_walk is not None and (not args.model_motion or args.motion_walk < 0):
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
    temporary_root = Path(tempfile.gettempdir()).resolve()
    with ExitStack() as cleanup:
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
    for source in (work / "scenario.txt", *sorted(work.glob("gametest*.xml")),
                   work / "signals/server-io-stats", work / "signals/inspection-custom.png",
                   work / "signals/inspection-renderer-version.png", work / "signals/inspection-transfer-limits.png",
                   work / "signals-restarted/inspection-offline.png",
                   *sorted(work.glob("signals*/maid-*.png")),
                   *sorted(work.glob("signals*/inspection-bundled-*.png")),
                   *sorted((work / "signals").glob("key-bindings-*"))):
        if source.is_file():
            shutil.copyfile(source, destination / source.name)
    print(f"Showcase evidence: {destination}", flush=True)


def run(args, work):
    source_mod = args.mod.resolve(strict=True)
    mod = work / ("fixture-input-" + source_mod.name)
    shutil.copyfile(source_mod, mod)
    print(f"OpenYSM SHA-256: {hashlib.sha256(mod.read_bytes()).hexdigest()}", flush=True)
    server_mod = mod
    if args.server_mod:
        server_source = args.server_mod.resolve(strict=True)
        server_mod = work / ("server-input-" + server_source.name)
        shutil.copyfile(server_source, server_mod)
        print(f"Dedicated server OpenYSM SHA-256: {hashlib.sha256(server_mod.read_bytes()).hexdigest()}", flush=True)
    restart_policy = args.restart_policy or args.migrate_policy
    java_home = args.jdk or os.environ.get("JAVA_HOME")
    java = str(Path(java_home).resolve() / "bin/java") if java_home else "java"
    javac = str(Path(java_home).resolve() / "bin/javac") if java_home else "javac"
    fabric_versions = MINIMUM_FABRIC if args.minimum_fabric else (LOADER, API, GAMETEST)
    print(f"Fabric Loader {fabric_versions[0]}, Fabric API {fabric_versions[1]}, GameTest {fabric_versions[2]}.", flush=True)
    client, server, api, gametest, natives, assets, asset_index, main_class = launch_inputs(args.gradle_home.resolve(), work, fabric_versions)
    maid_mods = copy_maid_mods(args.maid_mod, args.maid_config_api, work) if args.maid_mod else []
    mode = ("maid" if args.maid_mod else "smoke" if args.bind_smoke else "actions" if args.actions else "experience" if args.experience
            else "model-motion" if args.model_motion else "restart-policy" if restart_policy or args.default_mode else "current")
    env = sanitized_env()
    processors = 2 if args.stress_rounds else 4
    if args.stress_rounds:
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
    fixture = build_fixture(javac, work, client, mod, api, gametest, mode, maid_mods)
    old_fixture = old_mod = None
    if args.old_peer:
        old_mod = copy_historical_jar(args.old_peer, work)
        with zipfile.ZipFile(old_mod) as archive:
            metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata.get("version") != "2.6.6.6+mc26.2.showcase.2":
            raise RuntimeError("--old-peer requires the historical showcase .2 JAR")
        old_fixture = build_fixture(javac, work, client, old_mod, api, gametest, "old-peer")
    serv_dir = work / "server"
    setup_instance(serv_dir, [server_mod, api, gametest, fixture, *maid_mods])
    if args.migrate_policy:
        # The dedicated GameTest uses the default world directory. Give the world override a distinct cap.
        for directory, packed in (("config", 1_048_576), ("world/serverconfig", 786_432)):
            config = serv_dir / directory / "openysm_showcase-server.toml"
            config.parent.mkdir(parents=True)
            config.write_text(f"[showcase]\nAllowUploads = false\nMaxPackedBytes = {packed}\n"
                              "MaxUnpackedBytes = 1572864\nUploadsGlobal = 3\nUploadWindow = 2\n"
                              "PullsPerClient = 1\nPullsGlobal = 5\n", encoding="utf-8")
    roles = (*ROLES, *STRESS_PUBLISHERS[1:]) if args.stress_rounds else ROLES
    client_dirs = {role: work / role for role in roles}
    max_fps = 20 if args.stress_rounds else 30
    for role, directory in client_dirs.items():
        if role == "ViewerA" and args.old_peer:
            setup_instance(directory, [old_mod, api, old_fixture])
        else:
            setup_instance(directory, [mod, api, fixture, *maid_mods])
        view_distance = 6 if args.maid_model and role == "ViewerA" else 3
        (directory / "options.txt").write_text(f"renderDistance:{view_distance}\nsimulationDistance:5\n"
                                               f"pauseOnLostFocus:false\nenableVsync:false\nmaxFps:{max_fps}\n"
                                               "soundCategory_master:0.0\n"
                                               + ("guiScale:1\n" if args.maid_mod or args.experience or restart_policy or args.default_mode or args.actions and role == "ViewerA" else ""))
        if args.bind_smoke and role == "ViewerB":
            with (directory / "options.txt").open("a", encoding="utf-8") as settings:
                settings.write("version:4903\nonboardAccessibility:false\n")  # Minecraft 26.2 saved profile.
                for action, key in (("lock_roulette", "f6"), ("debug_animation", "f7"), ("open_extra_player_render", "f8")):
                    settings.write(f"key_key.openysm_showcase.{action}.desc:key.keyboard.{key}\n")

    imported_id = "showcase-fixture.ysm"
    action_id = "showcase-fixture"
    # The fixture import should leave the checked-out test sources untouched.
    sys.dont_write_bytecode = True
    if not args.bind_smoke:
        from scenario import (make_model, run_scenario, run_old_peer_scenario, run_actions_scenario,
                              run_experience, run_local_model)
        sound = None
        if args.maid_mod or args.actions and not args.action_source:
            asset = "minecraft/sounds/random/pop.ogg"
            index = json.loads((assets / "indexes" / f"{asset_index}.json").read_text())
            digest = index["objects"][asset]["hash"]
            sound = (assets / "objects" / digest[:2] / digest).read_bytes()
            if hashlib.sha1(sound).hexdigest() != digest:
                raise RuntimeError(f"Invalid cached audio asset {asset}")
        if args.action_source:
            source = args.action_source.resolve(strict=True)
            action_id += source.suffix
            for instance, source_dir in ((client_dirs["Publisher"], "custom"), (serv_dir, "server-models")):
                model_dir = instance / "config/openysm_showcase" / source_dir
                model_dir.mkdir(parents=True)
                shutil.copyfile(source, model_dir / action_id)
        elif args.maid_mod and args.maid_model:
            source = args.maid_model.resolve(strict=True)
            if not source.is_file(): raise RuntimeError("Expected a regular .ysm model file")
            custom = client_dirs["Publisher"] / "config/openysm_showcase/custom"
            custom.mkdir(parents=True)
            supplied = custom / "reported-maid.ysm"
            shutil.copyfile(source, supplied)
            print(f"Reported maid source SHA-256: {hashlib.sha256(supplied.read_bytes()).hexdigest()}", flush=True)
        elif args.maid_mod:
            from scenario import make_maid_models
            make_maid_models(client_dirs["Publisher"], sound)
            make_model(client_dirs["Publisher"], name="maid-cutover", size=32, seed=1210)
            legacy = client_dirs["Publisher"] / "config/openysm_showcase"
            custom = legacy / "custom"
            folder = custom / "maid-a"
            assert folder.resolve(strict=True) == work / "Publisher/config/openysm_showcase/custom/maid-a"
            source = custom / "maid-a.ysm"
            subprocess.run([*java_options, "-cp", classpath([*client, mod, fixture]),
                            "org.openysm.showcase.publication.test.PackedModelFixture", str(folder), str(source)],
                           cwd=work, env=env, check=True)
            shutil.rmtree(folder)
            (legacy / "cache/local-picker").mkdir(parents=True)
            (legacy / "cache/local-picker/key").write_bytes(bytes(range(56)))
            (legacy / "client_selection.json").write_text(json.dumps({"model_id": "default", "texture_id": "default"}))
            (legacy / "legacy-model-note.txt").write_bytes(b"fixture user file\n")
        elif args.experience:
            make_model(client_dirs["Publisher"], with_action=True, size=1152, alternate_texture=True)
            make_model(client_dirs["Publisher"], name="replacement-fixture", size=32, seed=1208)
            make_model(client_dirs["ViewerA"], name="private-fixture", size=32, alternate_texture=True)
            make_model(serv_dir, name="directory-fixture", size=32, alternate_texture=True, source_dir="server-models")
            make_model(serv_dir, name="server-private-fixture", size=32)
            make_model(serv_dir, name="server-built-fixture", size=32, source_dir="built")
            make_model(serv_dir, name="server-auth-fixture", size=32, source_dir="auth")
        elif args.local_model:
            source = args.local_model.resolve(strict=True)
            custom = client_dirs["Publisher"] / "config/openysm_showcase/custom"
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
        else:
            for role in ("Publisher", "ViewerB"):
                make_model(client_dirs[role], with_action=args.actions, sound=sound if role == "Publisher" else None)
        if restart_policy or args.default_mode:
            make_model(client_dirs["ViewerA"])
        if args.default_mode:
            make_model(serv_dir, name="directory-fixture", size=32, source_dir="server-models")
        if args.player_cache:
            for role in ("Publisher", "ViewerB"):
                make_model(client_dirs[role], name="showcase-shared", seed=1208)
        if args.actions:
            make_model(client_dirs["ViewerA"], name="settings-fixture", size=32, alternate_texture=True)
        if args.actions and not args.action_source:
            make_model(serv_dir, source_dir="server-models")
        if args.old_peer:
            make_model(serv_dir, name="showcase-directory", source_dir="server-models")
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
                 f"-Dshowcase.test.modelMotion={str(args.model_motion).lower()}"]

    with ExitStack() as stack:
        def boot_server(signals, port, suffix="", initial_roles=roles):
            signals.mkdir()
            return start(stack, [*java_for(serv_dir, signals, port), "-Xms256m", "-Xmx2g",
                                 f"-Dshowcase.test.initialRoles={','.join(initial_roles)}",
                                 f"-Dshowcase.test.uploadPolicy={str(restart_policy).lower()}",
                                 *(["-Dfabric-api.gametest.filter=openysm-showcase-test:*"] if args.maid_mod else []),
                                 "-Dfabric-api.gametest", "-Dfabric-api.gametest.disableControl=true",
                                 f"-Dfabric-api.gametest.report-file={work / f'gametest{suffix}.xml'}",
                                 "-cp", classpath(server), main_class["server"], "nogui"],
                         serv_dir, work / f"server{suffix}.log", env)

        def finish_server(server_process, signals):
            marker(signals, "done")
            if server_process.wait(timeout=30) != 0 or not (signals / "passed").is_file():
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
        initial_roles = roles[:2] if args.maid_mod else roles
        server_process = boot_server(signals, port, initial_roles=initial_roles)
        watch = [("Server", server_process)]
        wait_for("loopback listener", (signals / "server-ready").is_file, watch, args.timeout)
        env = {**env, "DISPLAY": start_display(stack, args.xvfb, work, env)}

        def boot_client(role, suffix=""):
            directory = client_dirs[role]
            handshake_options = []
            if args.appearance_handshake:
                handshake_options.append("-Dshowcase.test.handshake=true")
                if args.appearance_handshake == "late-policy" and role == "ViewerA":
                    handshake_options.append("-Dshowcase.test.delayHello=true")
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

        reboots = 0

        def reboot(while_stopped=None, joining=tuple(role for role in roles if role != "Publisher")):
            nonlocal signals, server_process, watch, reboots
            finish_server(server_process, signals)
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

            if args.appearance_handshake == "older-server":
                wait_for("missing channel status with no Hello and Public disabled", lambda: all(
                    handshake(role) == ["appearance_channel_missing", "0", "false", "1"] for role in roles), watch, args.timeout)
                message = "Older appearance channel identified. The Public button stayed disabled and no Hello was sent."
            else:
                wait_for("healthy control connection and pending delayed player", lambda:
                         handshake("Publisher")[:1] == ["ready"]
                         and handshake("ViewerA") == ["appearance_no_reply", "4", "false", "1"], watch, args.timeout)
                marker(signals, "release-appearance-handshake")
                wait_for("retry receives the policy and enables Public in the existing connection", lambda:
                         handshake("ViewerA") == ["ready", "5", "true", "1"], watch, args.timeout)
                message = "After four unanswered attempts, the fifth Hello enabled the Public button on the same connection."
            (work / "scenario.txt").write_text(message + "\n", encoding="utf-8")
            print(message, flush=True)
        elif args.old_peer:
            run_old_peer_scenario(args, work, signals, watch, marker, wait_for)
        elif args.actions:
            run_actions_scenario(args, work, signals, watch, restart, marker, wait_for, action_id, available_port)
        elif args.experience:
            run_experience(args, work, signals, watch, restart, marker, wait_for)
        elif args.maid_mod:
            from scenario import run_maid
            def join_late_viewer():
                role = roles[2]
                watch.append((role, boot_client(role, "-late")))
                join_clients(signals, watch, (role,))

            def reboot_maid_peers():
                return reboot(joining=tuple(role for role, _ in watch[1:]))

            run_maid(args, work, signals, watch, reboot_maid_peers, restart, join_late_viewer, marker, wait_for)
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
        finish_server(server_process, signals)
        if sentinels:
            for _, process in watch[1:]:
                terminate(process)
            for sentinel, original in sentinels.items():
                if not sentinel.is_file() or sentinel.read_bytes() != original:
                    raise RuntimeError(f"Historical data changed: {sentinel}")
            print(f"All {len(sentinels)} historical data sentinels survived unchanged.", flush=True)
        print("FABRIC SHOWCASE PASS.", flush=True)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, OSError, subprocess.SubprocessError, KeyboardInterrupt) as error:
        sys.exit(f"Showcase harness: {error}")
