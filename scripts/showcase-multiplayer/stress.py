"""Exercise simultaneous publishers and observers over isolated Fabric TCP."""

import math
import time

from scenario import DEFAULT_UPLOAD_BYTES, VIEWERS, require


def run_stress(rounds, publishers, work, signals, watch, restart, marker, wait_for, timeout):
    roles = (*publishers, *VIEWERS)
    history = []

    def note(text):
        history.append(text)
        (work / "scenario.txt").write_text("\n".join(history) + "\n", encoding="utf-8")
        print(text, flush=True)

    def read(path):
        try:
            return dict(line.split("=", 1) for line in path.read_text().splitlines())
        except FileNotFoundError:
            return {}

    def state(role):
        return read(signals / f"state-{role}")

    def number(role, key):
        return int(state(role).get(key, "0"))

    def wait(label, predicate):
        wait_for(label, predicate, watch, timeout)

    def acknowledged(path, action):
        try:
            return path.read_text() == action
        except FileNotFoundError:
            return False

    def clients(names, action):
        for name in names:
            marker(signals, f"action-{name}", action)
        wait(action, lambda: all(acknowledged(signals / f"applied-{name}", action) for name in names))

    def server(action):
        marker(signals, "server-action", action)
        wait(action, lambda: acknowledged(signals / "server-applied", action))

    def bodies():
        return list((work / "server").glob("**/openysm_showcase_server/saved-looks/*.look"))

    def models_loaded(hashes, viewers=VIEWERS):
        for role in viewers:
            snapshot = state(role)
            if any(snapshot.get(f"loaded-{name}") != hash_value for name, hash_value in hashes.items()):
                return False
        return True

    def all_published(revisions):
        for role in publishers:
            snapshot = state(role)
            if snapshot.get("clientStatus") in {"busy", "io_error", "invalid_package", "timeout", "pack_failed"}:
                raise RuntimeError(f"{role} publication failed: {snapshot['clientStatus']}")
            if (snapshot.get("selfKind") != "CUSTOM"
                    or int(snapshot.get("selfRevision", "0")) <= revisions[role]):
                return False
        return True

    wait("six policies and local fixture catalogs", lambda: all(state(role).get("ready") == "1" for role in roles)
         and all(state(role).get("localSource") == state(role).get("sharedSource") == "true" for role in publishers))
    server("stress-stage")
    require(all(state(role).get("operator") == "false" and state(role).get("maxPacked") == str(DEFAULT_UPLOAD_BYTES)
                for role in roles), "Fresh peers did not get the default upload cap without OP")
    clients(publishers, "public begin")
    wait("publishers accepted public mode", lambda: all(state(role).get("selfKind") == "DEFAULT" for role in publishers))
    note(f"Stress setup: {len(publishers)} non-OP publishers, {len(VIEWERS)} observers, {rounds} cycles, default upload policy.")

    total_upload = 0
    total_download = 0
    for cycle in range(rounds):
        shared = cycle % 2 != 0
        expected_count = 1 if shared else len(publishers)
        server(f"stress-away {cycle}")
        wait("both observers left the dimension", lambda: all(state(v).get("dimension") == "minecraft:the_nether" for v in VIEWERS))
        before_down = {role: number(role, "down") for role in VIEWERS}
        before_up = {role: number(role, "up") for role in publishers}
        revisions = {role: number(role, "selfRevision") for role in publishers}
        start = time.monotonic()
        clients(publishers, f"{'select-shared' if shared else 'select'} {cycle}")
        wait(f"four publications complete in round {cycle + 1}", lambda: all_published(revisions))
        upload_seconds = time.monotonic() - start
        hashes = {role: state(role)["selfSha"] for role in publishers}
        sizes = {role: number(role, "selfBytes") for role in publishers}
        unique = {hashes[role]: sizes[role] for role in publishers}
        require(len(unique) == expected_count and all(length > 196608 for length in unique.values()),
                "Unexpected model mix or fixture lost its multiple windows")
        require(all(number(role, "up") - before_up[role] == sizes[role] for role in publishers),
                "A producer sent a duplicate or partial model body")
        require(all(number(role, "down") == before_down[role] for role in VIEWERS),
                "An observer received body bytes in a different dimension")
        total_upload += sum(sizes.values())
        wait("only the current distinct body files remain", lambda: len(bodies()) == expected_count)
        server(f"io-stats upload-{cycle}")
        upload_stats = read(signals / "server-io-stats")
        require(upload_stats.get("bufferedUploadBytes") == "0", "Upload reservations remained after publication")
        if cycle == 0:
            require(int(upload_stats["directValidations"]) == len(publishers)
                    and int(upload_stats["stagedValidations"]) == 0, "The first four packages did not use direct validation")
            peak = int(upload_stats["peakBufferedUploadBytes"])
            require(max(sizes.values()) < peak <= 16 * (1 << 20), "Uploads did not overlap within the bounded memory lane")
            note(f"Four independent publications completed in {upload_seconds:.2f}s with {peak} peak reserved upload bytes.")

        server(f"stress-near {cycle}")
        start = time.monotonic()
        wait(f"all four models bind for both viewers in round {cycle + 1}", lambda: models_loaded(hashes))
        observer_bytes = {role: number(role, "down") - before_down[role] for role in VIEWERS}
        # Alternating the two sets retires the preceding bodies after their last owner
        # has a verified replacement. Returning to a retired set is a cold load.
        expected_bytes = sum(unique.values())
        require(set(observer_bytes.values()) == {expected_bytes},
                f"Unexpected cold observer bytes: {observer_bytes}, expected {expected_bytes}")
        total_download += sum(observer_bytes.values())
        server(f"io-stats view-{cycle}")
        download_stats = read(signals / "server-io-stats")
        reads = int(download_stats["physicalWindows"]) - int(upload_stats["physicalWindows"])
        read_bytes = int(download_stats["readBytes"]) - int(upload_stats["readBytes"])
        viewer_windows = len(VIEWERS) * sum(math.ceil(size / 196608) for size in unique.values())
        require(0 < reads <= viewer_windows and expected_bytes <= read_bytes <= expected_bytes * len(VIEWERS),
                f"Unexpected physical read counters: {reads} windows / {read_bytes} bytes")
        note(f"Cycle {cycle + 1}: {expected_count} distinct {'shared' if shared else 'independent'} body files, "
             f"both viewers rendered in {time.monotonic() - start:.2f}s, {sum(observer_bytes.values())} downloaded bytes, "
             f"{reads} physical windows and {read_bytes} read bytes.")
        server(f"stress-away warm-{cycle}")
        wait("observers stop tracking the unchanged models", lambda: all(
            state(v).get("dimension") == "minecraft:the_nether" for v in VIEWERS))
        warm_down = {role: number(role, "down") for role in VIEWERS}
        server(f"stress-near warm-{cycle}")
        wait("both observers render unchanged models after returning", lambda: models_loaded(hashes) and all(
            state(v).get("dimension") == "minecraft:overworld" for v in VIEWERS))
        require(all(number(role, "down") == warm_down[role] for role in VIEWERS), "Warm return downloaded a model body")
        if cycle == 1:
            restart("ViewerA")
            server("stress-near reconnect")
            wait("fresh observer rebuilt all shared appearances", lambda: models_loaded(hashes, ("ViewerA",)))
            require(number("ViewerA", "down") == number("ViewerA", "pulls") == 0,
                    "A restarted observer downloaded a committed shared model again")
            note("A restarted observer rendered all four shared appearances with zero requests and zero body bytes.")
        clients(publishers, f"local withdraw-{cycle}")
        wait("withdrawal retires every body and remote model", lambda: not bodies() and models_loaded(dict.fromkeys(publishers, "")))
        clients(publishers, f"public next-{cycle}")
        wait("returns to public default without upload", lambda: all(state(role).get("selfKind") == "DEFAULT" for role in publishers))

    note(f"Stress passed: {rounds * len(publishers)} explicit publications, {total_upload} upload bytes, "
         f"{total_download} cold download bytes, and zero server body files after the final withdrawal.")
