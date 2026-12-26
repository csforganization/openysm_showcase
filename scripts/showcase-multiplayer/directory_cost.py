"""Compare live directory reloads on two isolated Linux dedicated servers, one at a time."""

import argparse
from contextlib import ExitStack
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import shutil
from statistics import median
import subprocess
import tempfile
import zipfile

from dedicated_storage import STORAGE, isolated_command
from run import ROOT, launch_inputs, reserve_runner, sanitized_env, saved_on_shutdown, setup_instance, start, wait_for
from saved_worlds import distribution_classpath, libraries
from scenario import make_model

PACKS = 48
# First warm-up, then three pairs with the order reversed in the middle.
STATES = (False, False, True, True, False, False, True)
RESULT = re.compile(r"DIRECTORY_RESULT (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) (\d+)")


def resident_bytes(pid):
    # Linux process accounting for this dedicated JVM only, after the probe's full collection.
    status = Path(f"/proc/{pid}/smaps_rollup").read_text()
    match = re.search(r"^Rss:\s+(\d+) kB$", status, re.MULTILINE)
    if not match:
        raise RuntimeError("No aggregate RSS reading for the isolated dedicated JVM")
    return int(match[1]) * 1024


def compile_probe(work, server, api, runtime):
    path = work / "probe"
    path.mkdir()
    source = Path(__file__).with_name("DirectoryReloadProbe.java")
    cp = distribution_classpath(server, work / "compile", [*runtime, *libraries(api, path)])
    classes = work / "probe-classes"
    classes.mkdir()
    subprocess.run(["javac", "-J-XX:ActiveProcessorCount=1", "-proc:none", "-cp", cp,
                    "-d", classes, source], check=True)
    jar = work / "directory-cost-test.jar"
    with zipfile.ZipFile(jar, "x") as fixture:
        fixture.writestr("fabric.mod.json", json.dumps({
            "schemaVersion": 1, "id": "directory_cost_test", "version": "1.0.0", "environment": "server",
            "entrypoints": {"main": ["org.openysm.showcase.test.DirectoryReloadProbe"]},
            "depends": {"openysm_showcase_server": "*"}
        }))
        for file in classes.rglob("*.class"):
            fixture.write(file, file.relative_to(classes))
    return jar


def run(work, role, server, api, probe, runtime, main, icon):
    instance = work / role
    setup_instance(instance, [server, api, probe])
    (instance / "eula.txt").write_text("eula=true\n")
    (instance / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\n"
        "white-list=false\nenforce-whitelist=false\nenable-rcon=false\nenable-query=false\n"
        "level-type=minecraft:flat\nlevel-seed=122612\ngenerate-structures=false\ndifficulty=peaceful\n"
        "view-distance=3\nsimulation-distance=3\npause-when-empty-seconds=0\n")
    make_model(instance, name="shared", size=32, storage=STORAGE, source_dir="public-models")
    root = instance / "config" / STORAGE / "public-models"
    paths = []
    for index in range(PACKS):
        pack = root / f"pack-{index:02d}"
        pack.mkdir()
        (pack / "ysm-pack.json").write_text(json.dumps({"name": pack.name}))
        paths.append(pack / "ysm-pack.png")
    command = isolated_command(instance, runtime, main, ["-XX:+UseSerialGC", "-Xms256m"])
    print(role, "sha256", sha256(server.read_bytes()).hexdigest(), flush=True)
    log = instance / "probe.log"

    def lines():
        return log.read_text(errors="replace")

    rows = []
    with ExitStack() as processes:
        process = start(processes, command, instance, log, sanitized_env(), stdin=subprocess.PIPE)
        watch = [(role, process)]
        try:
            wait_for("dedicated startup", lambda: ")! For help, type" in lines(), watch, 720)
            previous = False
            for num, icons in enumerate(STATES, 1):
                if previous != icons:
                    for path in paths:
                        if icons:
                            shutil.copyfile(icon, path)
                        else:
                            path.unlink()
                    previous = icons
                (instance / f"measure-{num}").touch(exist_ok=False)
                wait_for("live reload", lambda: len(RESULT.findall(lines())) >= num, watch, 180)
                seq, count, heap, dispatch, elapsed, ticks, caller_cpu, process_cpu = map(int, RESULT.findall(lines())[-1])
                rss = resident_bytes(process.pid)
                if seq != num or count < 1 or (rows and count != rows[0][0]):
                    raise AssertionError("Catalog changed during measurement")
                print(f"sample={num} icons={int(icons)} models={count} heap_B={heap} dispatch_ns={dispatch}"
                      f" observed_ns={elapsed} ticks={ticks} caller_cpu_ns={caller_cpu}"
                      f" process_cpu_ns={process_cpu} rss_B={rss}", flush=True)
                rows.append((count, heap, dispatch, elapsed, ticks, caller_cpu, process_cpu, rss))
        finally:
            if process.poll() is None:
                process.stdin.write(b"stop\n")
                process.stdin.flush()
                process.wait(timeout=240)
        if process.returncode or not saved_on_shutdown(lines()):
            raise RuntimeError("The dedicated server did not save cleanly")
    deltas = []
    for index in (1, 3, 5):
        first, second = rows[index:index + 2]
        with_icons, without = (first, second) if STATES[index] else (second, first)
        deltas.append(with_icons[1] - without[1])
    costly = [row for row, icons in zip(rows, STATES) if icons]
    print(f"{role} median_live_delta_B={median(deltas)} median_dispatch_icons_ns={median(r[2] for r in costly)}"
          f" paired_delta_B={deltas} median_caller_cpu_icons_ns={median(r[5] for r in costly)}"
          f" median_process_cpu_icons_ns={median(r[6] for r in costly)}"
          f" median_rss_icons_B={median(r[7] for r in costly)} saved=true", flush=True)
    return rows[0][0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--before", type=Path, required=True, help="Showcase 1.2.5 Linux x64 server")
    parser.add_argument("--after", type=Path, required=True, help="Candidate Linux x64 server")
    args = parser.parse_args()
    with ExitStack() as stack:
        reserve_runner(stack, True)
        work = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix="showcase-directory-cost-")))
        home = Path(os.getenv("GRADLE_USER_HOME", ROOT / ".upstream-probe/gradle-home")).resolve()
        _, runtime, api, *_, entry = launch_inputs(home, work)
        before, after = args.before.resolve(strict=True), args.after.resolve(strict=True)
        probe = compile_probe(work, before, api, runtime)
        make_model(work, name="icon", size=512, seed=126)
        icon = work / "config/openysm_showcase_client/models/custom/icon/surface.png"
        print(f"packs={PACKS} icons_total_B={PACKS * icon.stat().st_size} gc=SerialGC heap_max_MiB=1536", flush=True)
        counts = [run(work, role, jar, api, probe, runtime, entry["server"], icon)
                  for role, jar in (("before", before), ("after", after))]
        if counts[0] != counts[1]:
            raise AssertionError("Different number of served models")
        print("Directory reload comparison passed. Both servers saved. No graphical clients.")


if __name__ == "__main__":
    main()
