"""Exercise persisted player choices across restarts of the current client/server pair in a loopback namespace."""

from contextlib import ExitStack
import hashlib
import json
import subprocess
import tomllib

from run import build_fixture, classpath, marker, offline_profile, saved_on_shutdown, setup_instance, start, start_display, wait_for
from scenario import make_model


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run_restart(args, work, client, server, java_options, env, main_class, natives, assets, asset_index,
                client_mod, server_mod, fixture, api, gametest, javac):
    serial = args.single_client
    unmodded = build_fixture(javac, work, client, api, api, gametest, "unmodded", requirements=())
    pair = client_mod, fixture
    host, other = work / "server", work / "other-server"
    publisher = work / "Publisher"
    for directory in (host, other):
        setup_instance(directory, [api])
        (directory / "eula.txt").write_text("eula=true\n")
        (directory / "server.properties").write_text(
            "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\n"
            "white-list=false\nenforce-whitelist=false\nenable-rcon=false\nenable-query=false\n"
            "level-name=Survival 2026\nlevel-type=minecraft:flat\nlevel-seed=249670925\ngenerate-structures=false\ndifficulty=peaceful\n"
            "view-distance=3\nsimulation-distance=3\nspawn-protection=0\npause-when-empty-seconds=0\n")
    config = host / "config/openysm_showcase_server-server.toml"
    config.parent.mkdir()
    config.write_text("[showcase]\nPersistAnimationState = true\n")
    for name in ("Publisher", "ViewerA", "ViewerB", "Plain", "Blocked"):
        directory = work / name
        setup_instance(directory, [api])
        (directory / "options.txt").write_text("renderDistance:3\npauseOnLostFocus:false\nmaxFps:10\nsoundCategory_master:0.0\n")
    make_model(publisher, size=64, with_action=True, alternate_texture=True, opaque_texture=True)
    client_config = publisher / "config/openysm_showcase_client-client.toml"
    client_config.write_text("[general]\nSoundVolume = 63\n")
    player = offline_profile("Publisher")
    world = host / "Survival 2026/openysm_showcase_server"
    saved = world / "saved-looks"
    preferences = "config/openysm_showcase_client/preferences/server-appearances"

    def original_files():
        return {path: sha(path) for folder in (publisher / "config/openysm_showcase_client/keys",
                                              publisher / "config/openysm_showcase_client/models/custom",
                                              work / "ViewerA/config/openysm_showcase_client/keys",
                                              host / "config/openysm_showcase_server/keys")
                for path in folder.rglob("*") if path.is_file()}

    def saved_look(texture):
        record = json.loads((saved / f"{player}.json").read_text())
        package, = saved.glob("*.look")
        digest = sha(package)
        require(record["texture"] == texture and record["body"]["sha256"] == digest, "Saved LOOK mismatch")
        choice, = (publisher / preferences).glob("*.json")
        preference = json.loads(choice.read_text())
        require(preference["mode"] == "PUBLIC" and preference["choice"]["texture"] == texture
                and preference["choice"]["packageHash"] == digest, "Public selection did not persist")
        vanilla, = (work / "ViewerA" / preferences).glob("*.json")
        require(json.loads(vanilla.read_text())["mode"] == "VANILLA", "Lost explicit vanilla selection")
        require(tomllib.loads(config.read_text())["showcase"]["PersistAnimationState"] is True
                and tomllib.loads(client_config.read_text())["general"]["SoundVolume"] == 63, "Lost an instance setting")
        return (world / "server-scope").read_text().strip(), digest, package.name, choice.name, preference["choice"]["sourceHash"]

    def install(directory, *artifacts):
        # Only relink the fixtures in this run's own temporary instances. Keep all other files in place.
        for number, artifact in enumerate(artifacts):
            link = directory / "mods" / f"test-{number}.jar"
            if link.is_symlink():
                link.unlink()
            link.symlink_to(artifact)

    def settings(instance):
        return [*java_options, "-Djava.net.preferIPv4Stack=true", "-Xms256m",
                f"-Duser.home={instance / 'home'}", f"-Djava.io.tmpdir={instance}"]

    def boot(directory, mod, label):
        install(directory, mod)
        log = work / f"server-{label}.log"
        process = start(stack, [*settings(directory), "-Xmx2g", "-cp", classpath(server), main_class["server"], "nogui"],
                        directory, log, env, stdin=subprocess.PIPE)
        watch.append((label, process))
        wait_for(f"{label} server", lambda: ")! For help, type" in log.read_text(errors="replace"), watch, args.timeout)
        # Done precedes SERVER_STARTED. Fabric can still reject an already-running client
        # until all startup callbacks return. Require the server to process a console command.
        ready = f"SHOWCASE_READY_{label}"
        process.stdin.write(f"say {ready}\n".encode())
        process.stdin.flush()
        wait_for(f"{label} first server tick", lambda: ready in log.read_text(errors="replace"), watch, args.timeout)
        print(f"{label} dedicated server ready after console acknowledgement", flush=True)
        return process, log

    def command(text):
        process.stdin.write((text + "\n").encode())
        process.stdin.flush()

    def shutdown():
        command("stop")
        require(process.wait(timeout=args.timeout) == 0 and saved_on_shutdown(log.read_text(errors="replace")),
                "Dedicated server did not save cleanly")
        # A client waiting at the title screen stays under observation between servers.
        watch.remove(next(item for item in watch if item[1] is process))

    def prepare(signals, stage, texture):
        marker(signals, "expected", texture)
        if stage in ("restore", "missing-source"):
            marker(signals, "approved-source", baseline[4])
        if stage == "isolated":
            marker(signals, "old-scope", baseline[0])

    def in_play(signals):
        if (signals / "join-failed").is_file():
            raise RuntimeError(f"{signals.name} disconnected before PLAY")
        return (signals / "joined").is_file()

    def join(name, pair, label, stage="restore", texture="accent"):
        directory = work / name
        install(directory, *pair)
        signals = work / f"{label}-{name}"
        signals.mkdir()
        prepare(signals, stage, texture)
        peer = start(stack, [*settings(directory), "-Xmx1536m", f"-Dorg.lwjgl.librarypath={natives}",
                            f"-Dshowcase.test.signals={signals}", f"-Dshowcase.test.role={name}", f"-Dshowcase.test.stage={stage}",
                            "-cp", classpath(client), main_class["client"], "--username", name, "--uuid", str(offline_profile(name)),
                            "--assetIndex", asset_index, "--assetsDir", str(assets), "--graphicsBackend", "opengl", "--width", "640",
                            "--height", "480", "--quickPlayMultiplayer", "127.0.0.1:25565"], directory, signals / "client.log",
                     {**env, "DISPLAY": display})
        watch.append((name, peer))
        wait_for(f"{label} {name} PLAY", lambda: in_play(signals), watch, min(args.timeout, 480))
        require((signals / "joined").read_text() == str(offline_profile(name)), f"{name} changed identity")
        if name.startswith("Viewer") and not serial:
            command(f"execute at Publisher run tp {name} ~ ~ ~3")
        return signals, peer

    def disconnect_owner(session):
        signals, _ = session
        offset = log.stat().st_size
        marker(signals, "disconnect")
        wait_for("owner back at title", (signals / "disconnected").is_file, watch, args.timeout)
        wait_for("server saw owner disconnect", lambda: b"Publisher lost connection:" in log.read_bytes()[offset:],
                 watch, args.timeout)
        for name in ("disconnect", "joined", "change", "accent", "surface", "checked", "old-scope", "approved-source"):
            (signals / name).unlink(missing_ok=True)

    def rejoin_owner(session, label, stage="restore", texture="surface"):
        signals, _ = session
        prepare(signals, stage, texture)
        marker(signals, "rejoin", stage)
        wait_for(f"{label} Publisher PLAY", lambda: in_play(signals), watch, args.timeout)
        for name in ("rejoin", "disconnected"):
            (signals / name).unlink()
        require((signals / "joined").read_text() == str(player), "Reconnected owner changed identity")
        print(f"{label} Publisher rejoined in the same client process.", flush=True)

    def leave(session):
        signals, peer = session
        marker(signals, "quit")
        require(peer.wait(timeout=args.timeout) == 0, f"{signals.name} did not exit cleanly")
        watch.remove(next(item for item in watch if item[1] is peer))

    def verify(session, texture):
        signals, _ = session
        wait_for(f"{signals.name} {texture} with persisted variable", (signals / texture).is_file, watch, args.timeout)
        scope, digest, up, down, restores, binding = (signals / texture).read_text().split()
        print(f"{signals.name} {texture}, v.season=winter, {binding}, upload={up}, download={down}, restore={restores}", flush=True)
        if not signals.name.startswith("initial-"):
            require(int(up) == 0, "Unexpected upload on restore")
        if binding == "matching-source":
            require(int(down) == 0, "Local source needlessly downloaded the saved body")
        if signals.name in ("missing-source-Publisher", "new-viewer-ViewerB"):
            require(int(down) == package_size, "Cold restore must download exactly one saved body")
        return scope, digest

    def negative(pair, label, stage, name="Publisher"):
        test = join(name, pair, label, stage)
        wait_for(label, (test[0] / "checked").is_file, watch, args.timeout)
        leave(test)
        if stage == "unmatched":
            check_no_traffic(test)
        print(f"{label} PLAY allowed, no automatic upload or restore", flush=True)

    def check_no_traffic(session):
        require("UNEXPECTED SHOWCASE TRAFFIC" not in (session[0] / "client.log").read_text(errors="replace"),
                f"Unexpected Showcase packets for {session[0].name}")

    def check_vanilla(pair, label, stage):
        test = join("ViewerA", pair, label, stage)
        wait_for("explicit Vanilla setting", (test[0] / "vanilla").is_file, watch, args.timeout)
        leave(test)
        print(f"{label} ViewerA retained explicit Vanilla mode.", flush=True)

    def check_vehicle(rider, watcher):
        # Use the same two ordinary clients. Check the update on the rider and on the other player.
        command('openysm_showcase model set ViewerA "//openysm-builtin/misc/1_alex" -')
        command("execute at ViewerA run summon minecraft:minecart ~ ~ ~")
        command("ride ViewerA mount @e[type=minecraft:minecart,limit=1]")
        for stage in ("cart-bound", "cart-cleared"):
            markers = [session[0] / stage for session in (rider, watcher)]
            wait_for(stage, lambda: all(p.is_file() for p in markers), watch, min(180, args.timeout))
            require(markers[0].read_text() == markers[1].read_text(), "Clients observed different minecarts")
            if stage == "cart-bound":
                command("openysm_showcase model clear ViewerA")
        command("ride ViewerA dismount")
        print("Rider and observer received the vehicle model and reset on the same minecart.", flush=True)

    with ExitStack() as stack:
        watch = []
        display = start_display(stack, args.xvfb, work, env)
        process, log = boot(host, server_mod, "initial")
        require(not list(saved.glob("*.look")) and not list(saved.glob("*.json")), "Expected a fresh empty server")
        owner = join("Publisher", pair, "initial", "seed")
        expected = verify(owner, "accent")
        if not serial:
            observer = join("ViewerA", pair, "initial", "seed")
            require(verify(observer, "accent") == expected, "Observer saw a different publication")
            check_vehicle(observer, owner)
            leave(observer)
        leave(owner)
        if serial:
            check_vanilla(pair, "initial", "seed")
        baseline = saved_look("accent")
        package_size = (saved / baseline[2]).stat().st_size
        preserved = original_files()
        require(baseline[:2] == expected, "Initial session did not persist the published body and scope")
        shutdown()
        require(saved_look("accent") == baseline, "Shutdown changed the saved selection")

        if args.check_recovery:
            # Only change the generated world while the dedicated server is stopped.
            identity = world / "server-scope"
            original_id = identity.read_bytes()
            snapshot = {path: sha(path) for path in saved.iterdir() if path.is_file()}
            identity.rename(work / "held-scope")
            process, log = boot(host, server_mod, "incomplete")
            shutdown()
            require("Public appearances unavailable" in log.read_text(errors="replace") and not identity.exists(),
                    "Server did not isolate the incomplete world or silently replaced its identity")
            require({path: sha(path) for path in saved.iterdir() if path.is_file()} == snapshot,
                    "Incomplete world copy changed during boot or shutdown")
            (work / "held-scope").rename(identity)
            require(identity.read_bytes() == original_id, "Incorrect world identity after repair")
            print("Incomplete copy still booted and saved Minecraft. No replacement scope or changed appearances.", flush=True)

            body = saved / baseline[2]
            backup = body.read_bytes()
            body.write_bytes(backup[:10])
            process, log = boot(host, server_mod, "damaged")
            returning = join("Publisher", pair, "damaged", "damaged", "accent")
            wait_for("graceful default on a damaged LOOK", (returning[0] / "checked").is_file, watch, args.timeout)
            leave(returning)
            shutdown()
            require(body.read_bytes() == backup[:10], "Failed restore touched the damaged body")
            body.write_bytes(backup)
            require(saved_look("accent") == baseline, "Failed restore overwrote the owner's preference or record")
            print("Damaged LOOK returned to the public default, preserved records and did not upload.", flush=True)

        process, log = boot(host, server_mod, "resumed")
        if args.check_recovery:
            blocker = work / "Blocked/config/openysm_showcase_client"
            blocker.parent.mkdir(exist_ok=True)
            blocker.write_bytes(b"preserve this file")
            negative(pair, "blocked-storage", "unmatched", "Blocked")
            warning = (work / "blocked-storage-Blocked/client.log").read_text(errors="replace")
            require("Client features disabled for this session" in warning and blocker.read_bytes() == b"preserve this file",
                    "An invalid client directory was overwritten or did not disable client features")
            print("Client storage conflict kept the original file, entered PLAY and sent no Showcase traffic.", flush=True)
        if serial:
            check_vanilla(pair, "resumed", "restore")
            negative((unmodded,), "absent", "unmatched", "Plain")
        owner = join("Publisher", pair, "resumed")
        require(verify(owner, "accent") == expected, "Owner lost appearance after restart")
        sessions = [owner]
        if not serial:
            plain = join("Plain", (unmodded,), "absent", "unmatched")
            wait_for("a client without Showcase playing beside a publisher", (plain[0] / "checked").is_file, watch, args.timeout)
            leave(plain)
            check_no_traffic(plain)
            observer = join("ViewerA", pair, "resumed")
            require(verify(observer, "accent") == expected, "Returning observer lost appearance after restart")
            sessions.append(observer)
        print("Client without Showcase stayed in PLAY with no Showcase traffic.", flush=True)
        require(all(sha(path) == digest for path, digest in preserved.items()), "A previous key or source file changed")
        for signals, _ in sessions:
            marker(signals, "expected", "surface")
        marker(owner[0], "change")
        for session in sessions:
            require(verify(session, "surface") == expected, "Changing the texture changed the publication")
        disconnect_owner(owner)
        rejoin_owner(owner, "reconnect")
        require(verify(owner, "surface") == expected, "Owner failed to reconnect")
        if not serial:
            leave(observer)
        disconnect_owner(owner)
        shutdown()
        require(saved_look("surface") == baseline, "The restart changed the stored body, scope or selection key")

        process, log = boot(other, server_mod, "independent")
        rejoin_owner(owner, "same-address-other-world", "isolated")
        wait_for("no previous selection on a different world", (owner[0] / "checked").is_file, watch, args.timeout)
        disconnect_owner(owner)
        print("Same address, different world. No automatic upload or restore.", flush=True)
        shutdown()
        require(not list((other / "Survival 2026/openysm_showcase_server/saved-looks").glob("*.look")),
                "Appearance copied to a different world")
        process, log = boot(host, server_mod, "restarted")
        rejoin_owner(owner, "restarted")
        require(verify(owner, "surface") == expected, "Owner lost appearance on server restart")
        if serial:
            leave(owner)
            reviewer = join("ViewerB", pair, "offline-preview", "inspect", "surface")
            command("op ViewerB")
            wait_for("fresh OP preview of offline player", (reviewer[0] / "inspected").is_file, watch, args.timeout)
            require((reviewer[0] / "inspected").read_text().split() == [*expected, "surface", str(package_size)],
                    "Offline preview did not fetch the exact stored body and updated texture")
            leave(reviewer)
            print("Fresh OP assembled the offline player's verified LOOK and updated texture.", flush=True)
        else:
            observer = join("ViewerB", pair, "new-viewer", texture="surface")
            require(verify(observer, "surface") == expected, "Fresh peer saw a stale or incorrect publication")
            leave(observer)
            leave(owner)
        shutdown()
        require(saved_look("surface") == baseline, "Restart changed the original save")
        if args.check_recovery:
            source = publisher / "config/openysm_showcase_client/models/custom/showcase-fixture"
            source.rename(work / "missing-source")
            process, log = boot(host, server_mod, "missing-source")
            owner = join("Publisher", pair, "missing-source", "missing-source", "surface")
            require(verify(owner, "surface") == expected, "The server's approved LOOK was unavailable without a local copy")
            leave(owner)
            shutdown()
            require(saved_look("surface") == baseline, "A missing local source altered the approved record")
            print("Missing local source recovered from the same approved publication with zero reupload.", flush=True)
        print("Saved looks passed. Same player, scope, LOOK, source, settings and preferences. New texture survived restart.", flush=True)
