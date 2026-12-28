"""Test Liequan's native recovery paths on loopback dedicated servers, with no game clients."""

import argparse
from contextlib import contextmanager, ExitStack
from hashlib import sha256
import json
import os
from pathlib import Path
import subprocess
import tempfile
import uuid
import zipfile

from dedicated_storage import core, isolated_command
from run import build_fixture, launch_inputs, marker, reserve_runner, sanitized_env, saved_on_shutdown, setup_instance, start, wait_for
from scenario import make_model, seed_saved_looks


@contextmanager
def dedicated(instance, mode, generation, runtime, main, version, digest):
    signals = instance / f"signals-{generation}"
    signals.mkdir()
    log = signals / "server.log"
    options = [f"-Dshowcase.test.signals={signals}", "-Dshowcase.test.regularDedicated=true",
               "-Dshowcase.test.port=25565", "-Dshowcase.test.carpetOwner=true", "-Dshowcase.test.roles=Publisher",
               f"-Dshowcase.test.maidStorage={str(mode == 'storage').lower()}"]
    with ExitStack() as stack:
        server = start(stack, isolated_command(instance, runtime, main, options), instance, log,
                       sanitized_env(), stdin=subprocess.PIPE)
        watch = [(mode, server)]

        def command(text):
            server.stdin.write((text + "\n").encode())
            server.stdin.flush()

        def action(name):
            marker(signals, "server-action", name)
            if name.startswith("maid-crash "):
                if server.wait(timeout=180) != 73:
                    raise AssertionError("Crash fixture did not halt after the first entity save")
            else:
                applied = signals / "server-applied"
                wait_for(name.split()[0], lambda: applied.is_file() and applied.read_text() == name, watch, 180)

        try:
            wait_for("dedicated server", (signals / "server-ready").is_file, watch, 480)
            command("carpet commandPlayer ops")
            command("execute in minecraft:overworld positioned 8 82 6 run player Publisher spawn")
            wait_for("server-only Carpet owner", (signals / "server-joined").is_file, watch, 120)
            if (signals / "server-joined").read_text() != "Carpet owner":
                raise AssertionError("Unexpected test peer")
            action("maid-stage")
            yield signals, action, watch
            if mode == "crash" and generation == 0:
                if server.returncode != 73:
                    raise AssertionError("Missing expected simulated interruption")
                outcome = "simulated interruption after entity save"
            else:
                command("stop")
                if server.wait(timeout=180) != 0 or not saved_on_shutdown(log.read_text(errors="replace")):
                    raise AssertionError("Dedicated fixture did not save and stop")
                outcome = "saved and stopped"
            if any((instance / "crash-reports").glob("crash-*.txt")):
                raise AssertionError("Unexpected Minecraft crash report")
            print(f"{mode} start {generation}, selected Liequan {version} SHA-256 {digest}, {outcome}", flush=True)
        except Exception:
            print("\n".join(log.read_text(errors="replace").splitlines()[-55:]), flush=True)
            raise


def check(work, mode, mods, runtime, main, maid, previous):
    instance = work / mode
    setup_instance(instance, mods)

    # Each call runs after the previous isolated JVM exited. Keep the world, config,
    # Showcase and fixture identical when replacing Liequan across a restart.
    def boot(generation):
        target, version = previous if previous and mode in ("crash", "storage") and generation == 0 else maid
        link = instance / "mods/showcase-test-liequan.jar"
        if link.is_symlink():
            link.unlink()
        link.symlink_to(target)
        digest = sha256(target.read_bytes()).hexdigest()
        return dedicated(instance, mode, generation, runtime, main, version, digest)

    (instance / "eula.txt").write_text("eula=true\n")
    (instance / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\n"
        "white-list=false\nenforce-whitelist=false\nallow-flight=true\nenable-rcon=false\nenable-query=false\n"
        "level-type=minecraft:flat\nlevel-seed=249670925\ngenerate-structures=false\nview-distance=4\n"
        "simulation-distance=4\npause-when-empty-seconds=0\n")
    make_model(instance, name="cfs-resurrection", size=32, storage="openysm_showcase_server", source_dir="public-models")
    records = seed_saved_looks(instance)
    if mode == "storage":
        with boot(0) as (signals, action, _):
            action("maid-storage-prepare")
            ids = (signals / "maid-storage-prepared").read_text()
            writer = (signals / "maid-storage-writer").read_text()
        for generation in (1, 2):
            with boot(generation) as (signals, action, _):
                action(f"maid-storage-check {ids} {writer}")
                writer = (signals / "maid-storage-writer").read_text()
                print((signals / "maid-storage-report").read_text().splitlines()[-1], flush=True)
        return
    subjects = [str(uuid.uuid4()) for _ in range(2 if mode == "crash" else 7)]
    files = [records / f"maid-{subject}.json" for subject in subjects]
    for path in files:
        path.write_text(json.dumps({"model": "cfs-resurrection", "texture": "surface", "maidMode": "PUBLIC"}))

    def restored(path):
        saved = json.loads(path.read_text())
        return (saved.get("model") == "cfs-resurrection" and saved.get("texture") == "surface"
                and "maidDeath" not in saved)

    with boot(0) as (signals, action, watch):
        action(f"maid-{mode} " + " ".join(subjects))
        if mode == "crash":
            pairs = (signals / "maid-crash-pairs").read_text()
        else:
            wait_for("ordinary retry after dimension change", lambda: restored(files[2]), watch, 120)
            pending = [files[0], *files[3:]]
            if files[1].exists() or any("maidDeath" not in json.loads(path.read_text()) for path in pending):
                raise AssertionError("Missing expired or pending state before the real stop callback")
    if mode == "crash":
        with boot(1) as (signals, action, _):
            action("maid-crash-check " + pairs)
            if not (signals / "maid-crash-restart").is_file() or not all(map(restored, files)):
                raise AssertionError("Expected recovery of the saved entity and retention of the orphan look")
    elif not all(map(restored, [*pending, files[2]])) or files[1].exists():
        raise AssertionError("Maid recovery was incomplete at shutdown")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ("server", "carpet", "maid", "config-api"):
        parser.add_argument("--" + option, type=Path, required=True)
    parser.add_argument("--previous-maid", type=Path,
                        help="Use this Liequan JAR for the initial save in crash and storage tests only")
    parser.add_argument("--case", choices=("resurrection", "crash", "storage"), action="append")
    parser.add_argument("--gradle-home", type=Path, default=os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    args = parser.parse_args()
    mods = [path.resolve(strict=True) for path in (args.server, args.carpet, args.config_api)]
    if args.previous_maid and args.case and not set(args.case).intersection({"crash", "storage"}):
        parser.error("--previous-maid needs a crash or storage restart")

    def liequan(path):
        path = path.resolve(strict=True)
        with zipfile.ZipFile(path) as jar:
            metadata = json.loads(jar.read("fabric.mod.json"))
            if metadata["id"] != "touhoulittlemaid-liequan":
                parser.error("Expected a Liequan maid JAR")
        return path, metadata["version"]

    maid = liequan(args.maid)
    previous = liequan(args.previous_maid) if args.previous_maid else None
    for mod in [*mods, maid[0], *([previous[0]] if previous else [])]:
        with mod.open("rb") as stream:
            print(mod.name, sha256(stream.read()).hexdigest(), flush=True)
    with ExitStack() as stack:
        reserve_runner(stack, True)
        folder = stack.enter_context(tempfile.TemporaryDirectory(prefix="showcase-maid-server-"))
        work = Path(folder).resolve()
        _, runtime, api, gametest, *_, launch = launch_inputs(args.gradle_home.resolve(), work)
        embedded = work / "core.jar"
        embedded.write_bytes(core(mods[0], "server"))
        for mode in dict.fromkeys(args.case or ["resurrection", "crash", "storage"]):
            compile_dir = work / (mode + "-compile")
            compile_dir.mkdir()
            fixture = build_fixture("javac", compile_dir, runtime, mods[0], api, gametest, "maid-server",
                                    compile_sides=[embedded], requirements=["openysm_showcase_server", "carpet",
                                                                           "touhoulittlemaid-liequan"],
                                    regular_dedicated=True, maid_storage_probe=mode == "storage")
            check(work, mode, [*mods, fixture, api], runtime, launch["server"], maid, previous)
            print(f"Dedicated maid {mode} PASS. No game clients started.", flush=True)


if __name__ == "__main__":
    main()
