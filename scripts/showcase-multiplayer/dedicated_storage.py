"""Check dedicated restart, recovery and manual reset with disposable copies of the current build."""

from contextlib import ExitStack
from hashlib import sha256
import json
import shutil
import subprocess
import tomllib
import zipfile
from pathlib import Path

from compare_backup import compare
from run import classpath, offline_profile, sanitized_env, saved_on_shutdown, setup_instance, start, wait_for
from scenario import make_model


LEVEL = "Survival 2026"
STORAGE = "openysm_showcase_server"
CONFIG = "config/openysm_showcase_server-server.toml"
DIRECTORIES = ("catalog-shared", "catalog-zip")


def core(jar, side):
    with zipfile.ZipFile(jar) as archive:
        metadata = json.loads(archive.read("fabric.mod.json"))
        if metadata["id"] != "openysm_showcase_" + side:
            raise ValueError(f"Incorrect {side} JAR")
        member, = metadata["jars"]
        return archive.read(member["file"])


def snapshot(directory):
    return {p.relative_to(directory): sha256(p.read_bytes()).digest()
            for p in directory.rglob("*") if p.is_file()}


def catalog_fingerprints(instance):
    path = instance / "config" / STORAGE / "cache/catalog.json"
    catalog = json.loads(path.read_text())["models"]
    models = [catalog["public-models|" + name] for name in DIRECTORIES]
    if not all("surface" in model["textures"] and "extra2" in model["animations"].get("extra", []) for model in models):
        raise AssertionError("Incomplete public model catalog after boot")
    return [model["source"]["fingerprint"] for model in models]


def isolated_command(instance, runtime, main, options=(), *, enforce_permissions=False):
    # Start only a dedicated server. A failed unshare or loopback setup must never fall back to the LAN.
    java = ["java", "--enable-native-access=ALL-UNNAMED", "-XX:ActiveProcessorCount=2", "-Xmx1536m",
            "-Dfile.encoding=UTF-8", "-Djava.net.preferIPv4Stack=true", f"-Duser.home={instance / 'home'}",
            f"-Djava.io.tmpdir={instance}",
            *[f"-Dminecraft.api.{name}.host=http://127.0.0.1:1" for name in ("session", "services", "profiles")],
            *options, "-cp", classpath(runtime), main, "nogui"]
    if enforce_permissions:
        # The temporary namespace needs root for loopback setup. Do not let the JVM
        # bypass the mode bits on the deliberately inaccessible test directory.
        java = ["setpriv", "--no-new-privs", "--bounding-set=-all", *java]
    return ["unshare", "--user", "--map-root-user", "--net", "--", "sh", "-c",
            'ip link set dev lo up && exec "$@"', "_", *java]


def boot(instance, runtime, main, expected_settings, *, unavailable=None, enforce_permissions=False, progress=None):
    command = isolated_command(instance, runtime, main, enforce_permissions=enforce_permissions)
    log = instance / "dedicated.log"
    storage = instance / LEVEL / STORAGE
    with ExitStack() as stack:
        process = start(stack, command, instance, log, sanitized_env(), stdin=subprocess.PIPE)
        try:
            wait_for("isolated dedicated server", lambda: ")! For help, type" in log.read_text(errors="replace"),
                     [("Server", process)], 480)
            # Minecraft prints Done before Fabric dispatches SERVER_STARTED. Observe
            # the mod opening the selected world before requesting the final save.
            if unavailable is None:
                wait_for("Showcase world storage", lambda: any(p.is_dir() for p in storage.glob("session-*")),
                         [("Server", process)], 60)
            else:
                wait_for("storage warning", lambda: unavailable in log.read_text(errors="replace"),
                         [("Server", process)], 60)
                if any(storage.glob("session-*")):
                    raise AssertionError("A disabled server opened a writable public appearance session")
            if progress is not None:
                if progress == "seed":
                    process.stdin.write(b"scoreboard objectives add sc_progress dummy\n"
                                        b"scoreboard players set ProbeBot sc_progress 126\n")
                process.stdin.write(b"execute if score ProbeBot sc_progress matches 126 run say SC_WORLD_PROGRESS_OK\n")
                process.stdin.flush()
                wait_for("original world score", lambda: "SC_WORLD_PROGRESS_OK" in log.read_text(errors="replace"),
                         [("Server", process)], 60)
            process.stdin.write(b"save-all flush\nstop\n")
            process.stdin.flush()
            if process.wait(timeout=180) != 0:
                raise AssertionError("Dedicated server did not exit cleanly")
        except Exception:
            print("\n".join(log.read_text(errors="replace").splitlines()[-20:]), flush=True)
            raise
    text = log.read_text(errors="replace")
    if (not saved_on_shutdown(text)
            or any((instance / "crash-reports").glob("crash-*.txt"))
            or not (instance / LEVEL / "level.dat").is_file() or any(storage.glob("session-*"))):
        raise AssertionError("Incomplete Showcase startup or Minecraft world save")
    if enforce_permissions and "AccessDeniedException" not in text:
        raise AssertionError("The isolated JVM did not encounter the unreadable model directory")
    for warning in ("Public appearances unavailable", "Server features disabled for this session"):
        if (warning in text) != (warning == unavailable):
            raise AssertionError(f"Unexpected state during startup: {warning}")
    actual = tomllib.loads((instance / CONFIG).read_text())["showcase"]
    changed = {k: (v, actual.get(k)) for k, v in expected_settings.items() if actual.get(k) != v}
    if changed:
        raise AssertionError(f"The server changed previously configured policies: {changed}")
    properties = (instance / "server.properties").read_text().splitlines()
    flags = ("online-mode", "enforce-secure-profile", "white-list", "enforce-whitelist")
    if (not all(f"{flag}=false" in properties for flag in flags) or "server-port=25565" not in properties
            or "server-ip=127.0.0.1" not in properties):
        raise AssertionError("Changed dedicated login or listener settings")
    paths = instance / "config" / STORAGE
    if not (paths / "keys/server_index").is_file():
        raise AssertionError("Missing server index")
    if not any(entry.get("name") == "ProbeBot" and entry.get("uuid") == str(offline_profile("ProbeBot"))
               for entry in json.loads((instance / "usercache.json").read_text())):
        raise AssertionError("Lost the saved offline profile")
    if not enforce_permissions:
        return snapshot(paths / "keys"), snapshot(paths / "public-models")


def new_instance(original, mods):
    setup_instance(original, mods)
    (original / "eula.txt").write_text("eula=true\n")
    (original / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\n"
        "white-list=false\nenforce-whitelist=false\nenable-rcon=false\nenable-query=false\n"
        f"level-name={LEVEL}\nlevel-type=minecraft:flat\nlevel-seed=122612\ngenerate-structures=false\n"
        "view-distance=3\nsimulation-distance=3\n")
    (original / "usercache.json").write_text(json.dumps([{
        "name": "ProbeBot", "uuid": str(offline_profile("ProbeBot")), "expiresOn": "2099-01-01 00:00:00 +0000"}]))


def check_restart(world, current, api, runtime, main, writer_command):
    original, moved = world.parent / "original", world.parent / "迁移后 新实例"
    new_instance(original, [api, current])
    make_model(original, name="catalog-shared", size=32, storage=STORAGE, source_dir="public-models", with_action=True)
    public = original / "config" / STORAGE / "public-models"
    with zipfile.ZipFile(public / "catalog-zip.zip", "x") as archive:
        for file in sorted((public / "catalog-shared").iterdir()):
            archive.write(file, file.name)
    settings = {"DefaultAppearanceMode": "VANILLA", "DefaultMaidAppearanceMode": "PUBLIC",
                "AllowUploads": True, "MaxUploadMB": 2.75,
                "PersistAnimationState": True, "UploadsGlobal": 3, "UploadWindow": 2,
                "PullsPerClient": 1, "PullsGlobal": 5, "PublicLookExpiryDays": 0, "MaidDeathLookExpiryDays": 27}
    settings["DefaultBotAppearanceMode"] = "VANILLA"
    (original / CONFIG).write_text("[showcase]\n" + "".join(f"{k} = {json.dumps(v)}\n" for k, v in settings.items()))
    expected = snapshot(world / STORAGE)
    shutil.copytree(world, original / LEVEL)
    previous = boot(original, runtime, main, settings)
    if snapshot(original / LEVEL / STORAGE) != expected:
        raise AssertionError("Unexpected saved data change on first boot")
    # Use the actual catalog from the first boot, then save both draft identities
    # through its own motion writer.
    old_keys = catalog_fingerprints(original)
    records = original / LEVEL / STORAGE / "saved-looks"
    player, = [p.stem for p in records.glob("*.json") if json.loads(p.read_text()).get("name") == "Alice"]
    subprocess.run([*writer_command, "--directory-drafts", records, player, *old_keys], cwd=world.parent, check=True)
    updated = snapshot(original / LEVEL / STORAGE)
    motion = (records / "motion.json").relative_to(original / LEVEL / STORAGE)
    if updated.keys() != expected.keys() or [k for k in updated if updated[k] != expected[k]] != [motion]:
        raise AssertionError("Current directory draft writer changed unexpected files")
    print("Dedicated original PASS save and stop", flush=True)
    setup_instance(moved, [api, current], original / "config")
    for name in ("eula.txt", "server.properties", "usercache.json"):
        if (original / name).is_file():
            shutil.copyfile(original / name, moved / name)
    shutil.copytree(original / LEVEL, moved / LEVEL)
    counts = compare(original, moved, Path(LEVEL))
    print(f"Dedicated backup PASS {len(counts)} sections, {sum(counts.values())} files", flush=True)
    after = boot(moved, runtime, main, settings)
    if after != previous or snapshot(moved / LEVEL / STORAGE) != updated:
        raise AssertionError("Unexpected data change after moving the current build to a fresh instance")
    if catalog_fingerprints(moved) != old_keys:
        raise AssertionError("Directory motion identities changed on restart")
    check_storage_recovery(moved, runtime, main, settings, updated, after)
    print(f"Dedicated restart PASS scope, records, bodies, motion, keys, profile, catalog, "
          f"folder+zip unchanged, {len(settings)} settings, save and stop", flush=True)
    check_operator_reset(original, runtime, main, previous, updated)
    return moved / LEVEL


def check_clean_upgrade(work, archived_server, current, api, runtime, main):
    """Create an old world from scratch. No existing instance or world is accepted."""
    original = work / "operator-rehearsal"
    new_instance(original, [])
    for jar in (api, archived_server):
        shutil.copyfile(jar, original / "mods" / jar.name)
    make_model(original, name="old-catalog", size=32, storage=STORAGE, source_dir="public-models")
    settings = {"AllowUploads": False, "PersistAnimationState": True, "MaxUploadMB": 1.5}
    (original / CONFIG).write_text("[showcase]\n" + "".join(f"{k} = {json.dumps(v)}\n" for k, v in settings.items()))
    print("Old Linux server", sha256(archived_server.read_bytes()).hexdigest(), flush=True)
    previous = boot(original, runtime, main, settings, progress="seed")
    if not previous[1] or "openysm_showcase_server 1.2.5" not in (original / "dedicated.log").read_text(errors="replace"):
        raise AssertionError("The archived server did not start with the expected catalog")
    print("1.2.5 confirmed world progress 126, saved all dimensions and stopped", flush=True)
    storage = original / LEVEL / STORAGE
    records = storage / "saved-looks"
    (records / f"{offline_profile('ProbeBot')}.json").write_text('{"model":"old-catalog","texture":"surface"}')
    (records / "motion.json").write_text('{"version":1,"drafts":[]}')
    check_operator_reset(original, runtime, main, previous, snapshot(storage), swap=(archived_server, current))


def check_operator_reset(original, runtime, main, previous, updated, *, swap=None):
    """Rehearse the operator's steps on the stopped, disposable original only."""
    world = original / LEVEL
    backup = original.parent / "held-aside"
    prior_scope = (world / STORAGE / "server-scope").read_text()
    overrides = [Path(LEVEL) / "serverconfig" / Path(CONFIG).name, Path("defaultconfigs") / Path(CONFIG).name]
    for relative in overrides:
        path = original / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("[showcase]\nAllowUploads = false\n")
    # Guard the other files in each directory with different sentinels. An offline
    # player's dummy file is never loaded as an actual Minecraft profile.
    retained = [world / "other-mod-data", world / "playerdata" / f"{offline_profile('ProbeBot')}.dat",
                original / "config/other-mod.toml", original / "config/openysm_showcase_client/models/custom/local.ysm",
                *((original / name).with_name("other-mod.toml") for name in overrides)]
    for i, file in enumerate(retained):
        file.parent.mkdir(parents=True, exist_ok=True)
        with file.open("xb") as stream:
            stream.write(f"retained-{i}".encode())
    keep = {file: file.read_bytes() for file in retained}
    targets = [Path("config") / STORAGE, Path(CONFIG), Path(LEVEL) / STORAGE, *overrides]
    if swap:
        if any(p.is_symlink() for p in original.rglob("*")):
            raise AssertionError("Expected an independent rehearsal instance")
        full = original.parent / "full-backup"
        initial = snapshot(original)
        shutil.copytree(original, full)
        if snapshot(full) != initial:
            raise AssertionError("Full backup did not match the stopped server")
        print(f"Old server stopped, full backup verified, {len(initial)} files", flush=True)
    for relative in targets:
        dest = backup / relative
        dest.parent.mkdir(parents=True, exist_ok=True)
        (original / relative).rename(dest)
    held = snapshot(backup)
    if (snapshot(backup / LEVEL / STORAGE) != updated or snapshot(backup / "config" / STORAGE / "keys") != previous[0]
            or snapshot(backup / "config" / STORAGE / "public-models") != previous[1]):
        raise AssertionError("Incomplete Showcase backup during manual reset")
    if swap:
        old, current = swap
        expected = {p: d for p, d in initial.items() if any(p.is_relative_to(t) for t in targets)}
        if held != expected or snapshot(original) != {p: d for p, d in initial.items() if p not in expected}:
            raise AssertionError("The manual step did not move exactly the five Showcase locations")
        print("All five Showcase locations moved outside before replacing the old JAR.", flush=True)
        (original / "mods" / old.name).rename(original.parent / old.name)
        shutil.copyfile(current, original / "mods" / current.name)
        print("New Linux server", sha256(current.read_bytes()).hexdigest(), flush=True)
    defaults = {"DefaultAppearanceMode": "LOCAL", "DefaultMaidAppearanceMode": "VANILLA",
                "DefaultBotAppearanceMode": "PUBLIC", "AllowUploads": True, "MaxUploadMB": 0.0,
                "PersistAnimationState": False, "UploadsGlobal": 4, "UploadWindow": 4, "PullsPerClient": 2,
                "PullsGlobal": 16, "PublicLookExpiryDays": 14, "MaidDeathLookExpiryDays": 1}
    new_keys, new_models = boot(original, runtime, main, defaults, progress="verify" if swap else None)
    fresh = world / STORAGE
    if (new_models or new_keys == previous[0] or (fresh / "server-scope").read_text() == prior_scope
            or any((fresh / "saved-looks").iterdir()) or any(file.read_bytes() != data for file, data in keep.items())
            or snapshot(backup) != held):
        raise AssertionError("Manual reset reused saved data or affected unrelated files")
    print(f"Operator reset PASS same world, new scope and keys, empty public records, "
          f"{len(defaults)} defaults, {len(keep)} unrelated files retained, backup unchanged", flush=True)
    if swap:
        identity = (fresh / "server-scope").read_bytes()
        if snapshot(full) != initial:
            raise AssertionError("First boot changed the full backup")
        print("First boot PASS confirmed world progress 126, saved all dimensions and stopped", flush=True)
        if (boot(original, runtime, main, defaults, progress="verify") != (new_keys, new_models)
                or (fresh / "server-scope").read_bytes() != identity or any((fresh / "saved-looks").iterdir())
                or snapshot(full) != initial or snapshot(backup) != held
                or any(file.read_bytes() != data for file, data in keep.items())):
            raise AssertionError("Restart changed the new identity, retained files or backups")
        print("Restart PASS confirmed world progress 126, saved all dimensions and stopped", flush=True)
        print("Owner rehearsal PASS. No game clients, user instance or live server involved.", flush=True)


def check_storage_recovery(instance, runtime, main, settings, expected, sources):
    """Use only the disposable test installation produced by check_restart()."""
    storage = instance / LEVEL / STORAGE
    config = instance / "config" / STORAGE
    key = config / "keys/server_index"
    scope = storage / "server-scope"
    original_key, original_scope = key.read_bytes(), scope.read_bytes()
    try:
        key.write_bytes(b'{"server_key":')
        damaged = snapshot(config)
        boot(instance, runtime, main, settings, unavailable="Server features disabled for this session")
        if damaged != snapshot(config) or expected != snapshot(storage):
            raise AssertionError("A damaged server index was overwritten or caused world data to change")
        key.write_bytes(original_key)
        before = snapshot(config)
        restricted = config / "public-models" / DIRECTORIES[0]
        permissions = restricted.stat().st_mode & 0o777
        try:
            restricted.chmod(0)
            boot(instance, runtime, main, settings, unavailable="Server features disabled for this session",
                 enforce_permissions=True)
        finally:
            restricted.chmod(permissions)
        if before != snapshot(config) or expected != snapshot(storage):
            raise AssertionError("An unreadable subdirectory changed the saved catalog or world")
        scope.unlink()
        missing = snapshot(storage)
        boot(instance, runtime, main, settings, unavailable="Public appearances unavailable")
        if missing != snapshot(storage) or scope.exists():
            raise AssertionError("An incomplete backup was mistaken for a fresh world")
    finally:
        key.write_bytes(original_key)
        scope.write_bytes(original_scope)
    if sources != boot(instance, runtime, main, settings) or expected != snapshot(storage):
        raise AssertionError("Repair with the original files did not restore this server")
    if len(catalog_fingerprints(instance)) != len(DIRECTORIES):
        raise AssertionError("Catalog entries did not recover")
    print("Dedicated repair PASS invalid server index, unreadable subdirectory, missing scope, original files restored, four clean stops", flush=True)
