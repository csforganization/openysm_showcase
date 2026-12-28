"""Verify current storage, channel isolation and optional operator steps using only disposable instances."""

import argparse
from contextlib import ExitStack
from hashlib import sha256
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import uuid
import zipfile

from compare_backup import compare
from compat_matrix import RELEASES, ROOT, archived, require_supported
from dedicated_storage import check_clean_upgrade, check_restart, core
from run import classpath, launch_inputs, reserve_runner

CHANNELS = Path(__file__).resolve().with_name("DistributionChannels.java")


# Negative channel tests and a clean-install rehearsal. Never feed old Showcase data to the new JAR.
SERVER_MANIFESTS = {
    "1.2.0": "37f6e840f842a6fab9aa601a3b831e07d98560875d6cffdf995cd0d4f7dce008",
    "1.2.1": "311251ad0726cc13c852c2001bed1d90290190cfa4a49144e515a63b2d2e6966",
    "1.2.2": "72bff099591141406f3fe2d508deb95306990f3c7c31ec99386e840e87f2a604",
    "1.2.3": "4943e87136b331c3d9a7783b99b449bdc8c34265910ad907d2a5146f8152c695",
    "1.2.4": "5329ad2b0f83c3a06a2cd4656c32f266c2fac39b164432c1e12e03261f8c7faa",
    "1.2.5": "106901f73fa93f3efa093138eb29beac9cd6fb9ec628b2921369c61e7d846852",
}


CLIENT_MANIFESTS = {
    "1.2.0": "da44ed3c4063b0d8956362651f20322a5656779dd91cc8204852850a07b77cd7",
    "1.2.1": "1378ba8ede34c1ae71350aff713e878cf2c47d21dd8d9b514f13b314cc464eb5",
    "1.2.2": "f45d9d95cdc4d535c64a360d5ba4b24f65059455da94b270a5d43f9743430242",
    "1.2.3": "55aebd6ffeb56ccb2e4591ebfd3771455788cff84f95c124671272da815b2bb7",
    "1.2.4": "4ac5785d9481c570fd526d0960478742efaf4a2b407c2e0fc44e93d94baaf635",
    "1.2.5": "fea8e871223240a3246564427fdec82260a777504bb160f010e8626d9fefce00"
}


def libraries(jar, folder):
    result = []
    with zipfile.ZipFile(jar) as archive:
        for name in archive.namelist():
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                target = folder / Path(name).name
                with target.open("xb") as file:
                    file.write(archive.read(name))
                result.append(target)
    return result


def distribution_classpath(jar, folder, dependencies):
    folder.mkdir()
    core, = libraries(jar, folder)
    return classpath([jar, core, *libraries(core, folder), *dependencies])


def run_probe(command, directory):
    result = subprocess.run(command, cwd=directory, text=True, stdout=subprocess.PIPE)
    if result.returncode:
        print(result.stdout, end="")
        raise RuntimeError(f"{command[command.index('-cp') + 2]} failed with exit code {result.returncode}")
    prefix = "Showcase channels "
    line, = [s for s in result.stdout.splitlines() if s.startswith(prefix)]
    channels = set(line.removeprefix(prefix).split())
    if len(channels) < 3:
        raise AssertionError("Incomplete channel inventory")
    return channels


def check_preferences(work, storage, cp, probe):
    original_client = work / "client-source"
    moved_client = work / "client-staged"
    preference_path = "config/openysm_showcase_client/preferences/server-appearances"
    bodies = storage / "saved-looks"
    record, = [p for p in bodies.glob("*.json") if json.loads(p.read_text()).get("name") == "Guest"]
    saved = json.loads(record.read_text())
    args = [(storage / "server-scope").read_text().strip(), str(uuid.uuid4()), record.stem,
            saved["model"], saved["body"]["sha256"]]
    original = None
    for operation, instance in (("save", original_client), ("load", moved_client)):
        if operation == "load":
            shutil.copytree(original_client, moved_client)
            if sum(compare(original_client, moved_client).values()) != 4:
                raise AssertionError("Incomplete copy of the four original preferences")
        directory = instance / preference_path
        directory.mkdir(exist_ok=True, parents=True)
        subprocess.run([
            "java", "-Xmx160m", "-XX:ActiveProcessorCount=1", "-cp", classpath([probe, cp]),
            "org.openysm.showcase.publication.client.PreferenceProbe", operation, directory, *args], cwd=probe, check=True)
        snapshot = {path.name: path.read_bytes() for path in directory.glob("*.json")}
        if len(snapshot) != 4 or original is not None and snapshot != original:
            raise AssertionError("Incorrect preference count or changed preferences after copying")
        original = snapshot
    print("Client preferences PASS four choices, copy and identity isolation", flush=True)


def check_channels(work, releases, current_cp, probe, dependencies):
    def channels(cp):
        return run_probe(["java", "-Xmx160m", "-XX:ActiveProcessorCount=1", "-cp", classpath([probe, cp]),
                          "org.openysm.showcase.publication.DistributionChannels"], probe)

    current = channels(current_cp)
    for side, manifests, deps in (("client", CLIENT_MANIFESTS, dependencies[0]),
                                  ("server", SERVER_MANIFESTS, dependencies[1])):
        for version, manifest in manifests.items():
            jar = archived(side, version, manifest, releases)
            declared = channels(distribution_classpath(jar, work / f"{side}-{version}", deps))
            overlap = declared & current
            if overlap:
                raise AssertionError(f"Pre-baseline channels still declared in the current core: {sorted(overlap)}")
            print(f"Channel isolation PASS {side} {version} declared={len(declared)} current={len(current)} common=0",
                  flush=True)


def check_world(work, home, client_jar, server_jar, dedicated, releases, rehearse_reset=False):
    require_supported(client_jar, "client")
    require_supported(server_jar, "server")
    if core(client_jar, "client") != core(server_jar, "server"):
        raise AssertionError("Use the matching candidate pair for the storage check")
    for jar in (client_jar, server_jar):
        print(f"{jar.name} SHA-256 {sha256(jar.read_bytes()).hexdigest()}", flush=True)
    client, server, api, *_, main_class = launch_inputs(home, work)
    libraries_api = libraries(api, work)
    dependencies = [*libraries_api, *client], [*libraries_api, *server]
    client_cp = distribution_classpath(client_jar, work / "current-client", dependencies[0])
    server_cp = distribution_classpath(server_jar, work / "current-server", dependencies[1])
    probe = work / "probe"
    probe.mkdir()
    reader = ROOT / "src/smoke/java/org/openysm/showcase/publication/server/ShowcaseSavedDataSmoke.java"
    for cp, sources in [(client_cp, [CHANNELS.with_name("PreferenceProbe.java"), CHANNELS]),
                        (server_cp, [CHANNELS.with_name("SavedWorldWriter.java"), reader])]:
        subprocess.run(["javac", "-J-XX:ActiveProcessorCount=1", "-proc:none", "-cp", cp, "-d", probe, *sources],
                       check=True, cwd=probe)
    if releases:
        check_channels(work, releases, client_cp, probe, dependencies)
    java = ["java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "--enable-native-access=ALL-UNNAMED",
            "-cp", classpath([probe, server_cp])]
    world = work / "租赁服 生存区"
    writer = [*java, "org.openysm.showcase.publication.server.SavedWorldWriter"]
    subprocess.run([*writer, world, "current"], cwd=work, check=True)
    storage = world / "openysm_showcase_server"
    # A manual backup alongside the real records must not become an extra player.
    (storage / "saved-looks" / "backup.json").write_text("{}", encoding="utf-8")
    check_preferences(work, storage, client_cp, probe)
    if dedicated:
        world = check_restart(world, server_jar, api, server, main_class["server"], writer)
    result = subprocess.run([*java, "org.openysm.showcase.publication.server.ShowcaseSavedDataSmoke", world],
                            cwd=work, text=True, stdout=subprocess.PIPE, check=True)
    print(result.stdout, end="")
    expected = f"Saved data PASS players=1020 maids=3 bots=1 pending=1 bodies=1 drafts={5 if dedicated else 3} opens=2"
    if [line for line in result.stdout.splitlines() if line.startswith("Saved data PASS")] != [expected]:
        raise AssertionError("Missing records, drafts or independent checks")
    print("Current storage verified. No game clients started.")
    if rehearse_reset:
        old = archived("server", "1.2.5", SERVER_MANIFESTS["1.2.5"], releases or RELEASES)
        reset = work / "reset"
        reset.mkdir()
        check_clean_upgrade(reset, old, server_jar, api, server, main_class["server"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client", type=Path, required=True, help="Current client JAR")
    parser.add_argument("--server", type=Path, required=True, help="Current Linux x64 server JAR")
    parser.add_argument("--dedicated", action="store_true", help="Also boot and restart the current dedicated server")
    parser.add_argument("--rehearse-reset", action="store_true",
                        help="Use a fresh temporary 1.2.5 server to verify cleanup before JAR replacement")
    parser.add_argument("--check-channels", type=Path, nargs="?", const=RELEASES, metavar="RELEASES",
                        help="Check pre-baseline distribution channels only, without loading any of their data")
    parser.add_argument("--gradle-home", type=Path, default=os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    args = parser.parse_args()
    with ExitStack() as stack:
        reserve_runner(stack, True)
        folder = stack.enter_context(tempfile.TemporaryDirectory(prefix="showcase-saved-worlds-"))
        check_world(Path(folder).resolve(), args.gradle_home.resolve(), args.client.resolve(strict=True),
                    args.server.resolve(strict=True), args.dedicated, args.check_channels, args.rehearse_reset)


if __name__ == "__main__":
    main()
