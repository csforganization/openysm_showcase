"""LookProtocol acceptance scenario for the isolated Fabric fixture."""

import hashlib
import math
import os
import json
import random
import struct
import time
import tomllib
import zlib


PUBLISHER = "Publisher"
VIEWERS = ("ViewerA", "ViewerB")
CANCEL_PULL_ID = 1_000_001
DEFAULT_UPLOAD_MB = 0
FRAME_BYTES = 256 << 20
DEFAULT_UPLOAD_BYTES = (DEFAULT_UPLOAD_MB << 20) or FRAME_BYTES
PUBLIC_GENERATION = "20"
LOW_UPLOAD_BYTES = 1 << 17


def make_model(instance, name="showcase-fixture", with_action=False, storage="openysm_showcase_client", sound=None,
               size=256, seed=1206, alternate_texture=False, source_dir="custom", opaque_texture=False, cutover_attachments=False,
               bitmap_width=None):
    """Generate a legacy folder model with a small multi-window runtime texture."""
    root = instance / "config" / storage
    if storage == "openysm_showcase_client":
        root = root / "models"
    model = root / source_dir / name
    model.mkdir(parents=True)
    geometry = {
        "format_version": "1.12.0",
        "minecraft:geometry": [{
            "description": {"identifier": "geometry.showcase_fixture", "texture_width": size,
                            "texture_height": size, "visible_bounds_width": 2, "visible_bounds_height": 2,
                            "visible_bounds_offset": [0, 1, 0]},
            "bones": [{"name": "head", "pivot": [0, 24, 0],
                       "cubes": [{"origin": [-4, 24, -4], "size": [8, 8, 8], "uv": [0, 0]}]}],
        }],
    }
    for name in ("main.json", "arm.json"):
        (model / name).write_text(json.dumps(geometry), encoding="utf-8")
    rng = random.Random(seed)
    width = size if bitmap_width is None else bitmap_width
    def row():
        rgba = bytearray(rng.randbytes(width * 4))
        if opaque_texture:
            rgba[3::4] = b"\xff" * width
        return b"\0" + rgba

    pixels = b"".join(row() for _ in range(size))

    def png_chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    def png(scanlines, color_type=6):
        return (b"\x89PNG\r\n\x1a\n"
                + png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, size, 8, color_type, 0, 0, 0))
                + png_chunk(b"IDAT", zlib.compress(scanlines))
                + png_chunk(b"IEND", b""))

    texture_name = "§aSurface" if sound is not None else "surface"
    (model / f"{texture_name}.png").write_bytes(png(pixels))
    if alternate_texture:
        accent = (png((b"\0" + b"\x80\xff" * width) * size, color_type=4) if cutover_attachments
                  else png((b"\0" + b"\x28\xa9\xdc\xff" * width) * size))
        (model / "accent.png").write_bytes(accent)
    if cutover_attachments:
        for locator in ("ElytraLocator", "LeftShoulderLocator"):
            geometry["minecraft:geometry"][0]["bones"].append({"name": locator, "pivot": [0, 21, 2]})
        (model / "main.json").write_text(json.dumps(geometry), encoding="utf-8")
        attached = {"model": "main.json", "texture": "accent.png"}
        (model / "ysm.json").write_text(json.dumps({
            "metadata": {"name": "showcase-fixture"},
            "properties": {"default_texture": "surface", "extra_animation": {"extra0": "Long turn", "extra1": "Short turn", "extra2": "Looping turn"}},
            "files": {"player": {"model": {"main": "main.json", "arm": "arm.json"},
                                 "animation": {"extra": "extra.animation.json"}, "texture": ["surface.png", "accent.png"]},
                      "vehicles": {"minecraft:minecart": attached}, "projectiles": {"minecraft:arrow": attached}},
        }), encoding="utf-8")
    if sound is not None:
        add_parity_assets(model, sound, geometry, png_chunk, texture_name)
    if with_action:
        animations = {key: {"loop": False, "animation_length": seconds,
                            "bones": {"head": {"rotation": {"0.0": [0, 0, 0],
                                        str(seconds): [0, 90, 0]}}}}
                      for key, seconds in (("extra0", 30.0), ("extra1", 2.0))}
        if sound is not None:
            animations["extra3"] = {"loop": "hold_on_last_frame", "animation_length": 1.5,
                                    "bones": {"head": {"rotation": {"0.0": [0, 0, 0], "1.5": [0, 70, 0]}}}}
            animations["parity_loop"] = {
                "loop": True, "animation_length": 1.0,
                "timeline": {"0.2": ["v.fixture_timeline = fn.fixture_math(7);"],
                             "0.6": ["v.fixture_particle = ysm.particle('minecraft:happy_villager');"]},
                "sound_effects": {"0.4": {"effect": "fixture_pop"}},
                "bones": {"head": {"position": ["math.random(2, 3)", 0, 0]}},
            }
        animations["extra2"] = {"loop": True, "animation_length": 2.0,
                                "bones": {"head": {"rotation": {"0.0": [0, 0, 0], "1.0": [0, 90, 0],
                                                                 "2.0": [0, 0, 0]}}}}
        (model / "extra.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": animations}))
        (model / "info.json").write_text(json.dumps({"extra_animation_names": ["Long turn", "Short turn", "Looping turn"]}))


def add_parity_assets(model, sound, geometry, png_chunk, texture_name):
    sub_geometry = json.loads(json.dumps(geometry))
    description = sub_geometry["minecraft:geometry"][0]["description"]
    description["texture_width"] = description["texture_height"] = 32
    for name in ("fixture_attachment_private", "fixture_attachment_snapshot", "fixture_attachment_owner_local",
                 "fixture_attachment_latched"):
        sub_geometry["minecraft:geometry"][0]["bones"].append({"name": name, "pivot": [0, 4, 0],
                                                             "cubes": [{"origin": [-1, 3, -1], "size": [2, 2, 2], "uv": [0, 0]}]})
    (model / "attached.json").write_text(json.dumps(sub_geometry), encoding="utf-8")
    (model / "attached.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
        "attachment_pose": {"loop": True, "animation_length": 1, "bones": {
            "fixture_attachment_private": {"scale": "v.roaming.fixture_attachment_init / 1000000"},
            "fixture_attachment_snapshot": {"scale": "v.roaming.fixture_outfit ?? 2"},
            "fixture_attachment_owner_local": {"scale": "(v.roaming.fixture_local_init ?? 500000) / 1000000"},
            "fixture_attachment_latched": {"scale": "v.roaming.fixture_attachment_owner_on_entry"},
        }},
    }}), encoding="utf-8")
    (model / "attached.controller.json").write_text(json.dumps({"format_version": "1.10.0", "animation_controllers": {
        kind + ".pre_main": {"initial_state": "start", "states": {"start": {
            "on_entry": [f"v.roaming.fixture_attachment_init = {value};",
                         "v.roaming.fixture_attachment_owner_on_entry = (v.roaming.fixture_local_init ?? 500000) / 1000000;"],
            "animations": ["attachment_pose"],
        }}} for kind, value in (("vehicle", 2000000), ("projectile", 3000000))
    }}), encoding="utf-8")
    attached_png = (b"\x89PNG\r\n\x1a\n"
                    + png_chunk(b"IHDR", struct.pack(">IIBBBBB", 32, 32, 8, 6, 0, 0, 0))
                    + png_chunk(b"IDAT", zlib.compress((b"\x00" + b"\xfb\x30\x81\xff" * 32) * 32))
                    + png_chunk(b"IEND", b""))
    (model / "attached.png").write_bytes(attached_png)
    attached = {"model": "attached.json", "texture": "attached.png", "animation": "attached.animation.json",
                "controller": "attached.controller.json"}
    geometry["minecraft:geometry"][0]["bones"].append({"name": "fixture_outfit", "pivot": [0, 19, 0],
                                                       "cubes": [{"origin": [-4, 16, -3], "size": [8, 6, 6], "uv": [0, 0]}]})
    for name in ("fixture_child_pose", "fixture_dotted_root_pose", "fixture_grandchild_pose", "fixture_parallel_child_pose"):
        geometry["minecraft:geometry"][0]["bones"].append({"name": name, "pivot": [0, 18, 0],
                                                           "cubes": [{"origin": [0, 18, 0], "size": [2, 2, 2], "uv": [0, 0]}]})
    item_clips = {}
    sleeve_clips = {}
    arm_bones = []
    bones = geometry["minecraft:geometry"][0]["bones"]
    for side, slots in (("Right", ("hold_mainhand", "use_mainhand", "swing")),
                        ("Left", ("hold_offhand", "use_offhand", "swing_offhand"))):
        arm, grip = side + "Arm", side + "HandLocator"
        bones.append({"name": arm, "pivot": [0, 18, 0]})
        bones.append({"name": grip, "parent": arm, "pivot": [0, 12, 0]})
        # The separate arm export moved the shoulder and renumbered the sleeve. An unrelated
        # namesake, a duplicate surface and an explicit fp_arm scale must remain independent.
        arm_bones.append({"name": arm, "pivot": [0, 21, 0]})
        for index, name in enumerate(("sleeve", "independent", "duplicate")):
            track = side + name
            sleeve_clips[track] = {"scale": "v.roaming.fixture_outfit ?? 1"}
            surface = {"origin": [index + 2, 12, 0], "size": [1, 3, 2], "uv": [0, 0]}
            bones.append({"name": track, "parent": arm, "pivot": [0, 12, 0], "cubes": [surface]})
            if name == "duplicate":
                bones.append({"name": track + "2", "parent": arm, "pivot": [0, 12, 0], "cubes": [surface]})
            arm_bones.append({"name": track + "FP", "parent": arm, "pivot": [0, 15, 0],
                              "cubes": [{**surface, "origin": [index + 2, 15, 0]}]})
        arm_bones.append({"name": side + "sleeve", "parent": arm, "pivot": [0, 15, 0],
                          "cubes": [{"origin": [9, 15, 0], "size": [1, 3, 2], "uv": [0, 0]}]})
        for prop in ("primary", "other"):
            bones.append({"name": side + prop, "parent": arm, "pivot": [0, 12, 0],
                          "cubes": [{"origin": [0, 12, 0], "size": [1, 2, 1], "uv": [0, 0]}]})
        for slot in slots:
            for phase, prop in (("$minecraft:apple", "primary"), (":continued", "primary"), (":different", "other")):
                item_clips[slot + phase] = {"loop": True, "bones": {grip: {"scale": 0}, side + prop: {"scale": 1}}}
    math_probes = {
        "fixture_curve": "math.hermite_blend((v.roaming.fixture_outfit ?? 1) * 0.5 + 0.25)",
        "fixture_alias": "math.hermite(0.5)",
        "fixture_fixed": "math.random_integer(3, 3)",
        "fixture_dice": "math.die_roll_integer(3, 2, 2)",
        "fixture_angle": "math.atan2(1, 0)",
    }
    for name in math_probes:
        geometry["minecraft:geometry"][0]["bones"].append({"name": name, "pivot": [0, 0, 0]})
    (model / "main.json").write_text(json.dumps(geometry), encoding="utf-8")
    arm_geometry = {**geometry["minecraft:geometry"][0], "bones": arm_bones}
    (model / "arm.json").write_text(json.dumps({"format_version": "1.12.0", "minecraft:geometry": [arm_geometry]}), encoding="utf-8")
    (model / "arm.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
        "parallel0": {"loop": True, "bones": {side + "independentFP": {"scale": 1.25} for side in ("Right", "Left")}},
    }}), encoding="utf-8")
    (model / "main.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
        "parallel7": {"loop": True, "animation_length": 1,
                      "bones": {"fixture_outfit": {"scale": "(v.roaming.fixture_outfit ?? 1) * (v.roaming.fixture_local_init > 1000000)"},
                                **sleeve_clips, **{name: {"scale": expr} for name, expr in math_probes.items()}}},
        **item_clips,
        "hold_mainhand$minecraft:stick": {"loop": True, "animation_length": 1},
        "fixture_secondary": {"loop": True, "animation_length": 1},
        "fixture_child": {"loop": True, "bones": {"fixture_child_pose": {"scale": 2}}},
        "fixture_dotted_root": {"loop": True, "bones": {"fixture_dotted_root_pose": {"scale": 3}}},
        "fixture_grandchild": {"loop": True, "bones": {"fixture_grandchild_pose": {"scale": 4}}},
        "fixture_parallel_child": {"loop": True, "bones": {"fixture_parallel_child_pose": {"scale": 5}}},
    }}), encoding="utf-8")
    (model / "ysm.json").write_text(json.dumps({
        "metadata": {"name": "Generated parity fixture", "authors": [
            {"name": "No image"}, {"name": "Same", "avatar": "attached.png"},
            {"name": "Same", "avatar": f"{texture_name}.png"}]},
        "properties": {"default_texture": texture_name, "width_scale": 0.625, "height_scale": 0.75,
                       "extra_animation": {"extra0": "Long turn", "extra1": "Short turn"},
                       "extra_animation_buttons": [{"id": "fixture_palette", "name": "Fixture palette",
                           "config_forms": [{"type": "checkbox", "title": "Outfit", "value": "v.roaming.fixture_outfit"},
                                             {"type": "radio", "title": "Palette",
                               "value": "v.fixture_radio == 'cobalt' ? 1 : 0",
                               "labels": {"Ochre": "v.fixture_radio = 'ochre';",
                                          "Cobalt": "v.fixture_radio = 'cobalt';"}}]}]},
        "files": {"player": {"model": {"main": "main.json", "arm": "arm.json"}, "texture": f"{texture_name}.png",
                             "animation": {"main": "main.animation.json", "extra": "extra.animation.json", "fp_arm": "arm.animation.json"},
                             "animation_controllers": ["parity.controller.json"]},
                  "vehicles": {"minecraft:minecart": attached}, "projectiles": {"minecraft:arrow": attached}},
    }), encoding="utf-8")
    (model / "parity.controller.json").write_text(json.dumps({
        "format_version": "1.10.0",
        "animation_controllers": {"player.pre_main": {"initial_state": "start", "states": {
            "start": {"on_entry": ["v.fixture_entry = 29;"], "transitions": [{"running": "v.fixture_entry == 29"}],
                      "on_exit": ["v.fixture_exit = 31;"]},
            "running": {"animations": ["parity_loop"], "on_entry": ["v.fixture_running = 37;"]},
        }}, "player.hold_mainhand": {"initial_state": "hold", "states": {
            "hold": {"animations": ["hold_mainhand$minecraft:stick", {"fixture_secondary": "(v.roaming.fixture_outfit ?? 1) == 0"}]},
        }}, "player.post_main_fixture": {"initial_state": "idle", "states": {
            "idle": {"transitions": [{"ysm-entry-raise": "(v.roaming.fixture_outfit ?? 1) == 0"}]},
            "ysm-entry-raise": {"transitions": [{"idle": "(v.roaming.fixture_outfit ?? 1) != 0"}]},
        }}, "player.post_main_fixture.raise": {"initial_state": "raised", "states": {
            "raised": {"animations": ["fixture_child"]},
        }}, "player.post_main_fixture.unrelated": {"initial_state": "idle", "states": {
            "idle": {"animations": ["fixture_dotted_root"]},
        }}, "player.post_hold": {"initial_state": "idle", "states": {
            "idle": {"transitions": [{"ysm-entry-outer": "(v.roaming.fixture_outfit ?? 1) == 0"}]},
            "ysm-entry-outer": {"transitions": [{"idle": "(v.roaming.fixture_outfit ?? 1) != 0"}]},
        }}, "player.post_hold.outer": {"initial_state": "ysm-entry-inner", "states": {
            "ysm-entry-inner": {},
        }}, "player.post_hold.outer.inner": {"initial_state": "inner", "states": {
            "inner": {"animations": ["fixture_grandchild"]},
        }}, "player.parallel_fixture": {"initial_state": "idle", "states": {
            "idle": {"transitions": [{"ysm-entry-raise": "(v.roaming.fixture_outfit ?? 1) == 0"}]},
            "ysm-entry-raise": {"transitions": [{"idle": "(v.roaming.fixture_outfit ?? 1) != 0"}]},
        }}, "player.parallel_fixture.raise": {"initial_state": "raised", "states": {
            "raised": {"animations": ["fixture_parallel_child"]},
        }}},
    }), encoding="utf-8")
    (model / "functions").mkdir()
    (model / "functions/fixture_math.molang").write_text(
        "t.total = 0; loop(3, { t.total = t.total + 2; }); "
        "return t.total == 6 ? math.random(16, 17) + t.total : 0;", encoding="utf-8")
    (model / "functions/fixture_send.molang").write_text("ysm.sync(41);", encoding="utf-8")
    (model / "functions/fixture_alias@player_ctrl_post_hold_ctrl_outer_ctrl_inner.molang").write_text(
        "v.fixture_alias_seen = 1;", encoding="utf-8")
    # This valid model-local value intentionally exceeds the separate network scalar limit.
    (model / "functions/outfit@player_init.molang").write_text("v.roaming.fixture_local_init = 2000000;", encoding="utf-8")
    (model / "functions/fixture_receive@sync.molang").write_text("v.fixture_sync = args[0];", encoding="utf-8")
    (model / "sounds").mkdir()
    (model / "sounds/fixture_pop.ogg").write_bytes(sound)


def require(condition, detail):
    if not condition:
        raise RuntimeError(detail)


def require_legacy_configs_unchanged(work):
    require((work / PUBLISHER / "config/openysm_showcase-client.toml").read_bytes()
            == b"[general]\nSoundVolume = 17\n", "Legacy client TOML changed")
    require((work / "server/config/openysm_showcase-server.toml").read_bytes()
            == b"[showcase]\nMaxUploadMB = 1.0\n", "Legacy server TOML changed")


def assert_legacy_config_hashes(work, signals):
    hashes = json.loads((signals / "legacy-config-hashes.json").read_text(encoding="ascii"))
    for relative, name in (("Publisher/config/openysm_showcase-client.toml", "openysm_showcase-client.toml"),
                           ("server/config/openysm_showcase-server.toml", "openysm_showcase-server.toml")):
        path = work / relative
        require(hashlib.sha256(path.read_bytes()).hexdigest() == hashes[name],
                f"Legacy config was changed or migrated: {path}")


def run_experience(args, work, signals, watch, restart, marker, wait_for):
    def note(message):
        with (work / "scenario.txt").open("a", encoding="utf-8") as report:
            report.write(message + "\n")
        print(message, flush=True)

    def wait(description, predicate, timeout=None):
        wait_for(description, predicate, watch, args.timeout if timeout is None else timeout)

    def state(role):
        report = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in report.read_text().splitlines()) if report.is_file() else {}

    def get(role, key):
        return state(role).get(key, "")

    def applied(request, acknowledgement, action):
        marker(signals, request, action)
        response = signals / acknowledgement
        wait(action, lambda: response.is_file() and response.read_text() == action)

    def client(role, action):
        applied(f"action-{role}", f"applied-{role}", action)

    def server(action):
        applied("server-action", "server-applied", action)

    def public_mode(role, stage):
        client(role, f"look-menu {stage}")
        client(role, "look-mode public")
        client(role, f"look-confirm {stage}")
        wait(f"{role} entered Public", lambda: get(role, "clientMode") == "PUBLIC")

    def publication_work():
        owner = state(PUBLISHER)
        return tuple(int(owner[key]) for key in ("packCalls", "offers", "up"))

    wait("Showcase policy on all peers", lambda: all(get(role, "ready") == "1" for role in (PUBLISHER, *VIEWERS)))
    assert_legacy_config_hashes(work, signals)
    server("catalog-scope startup")
    require_legacy_configs_unchanged(work)
    require(get(PUBLISHER, "maxUploadBytes") == str(DEFAULT_UPLOAD_MB << 20), "Legacy server TOML was applied")
    require((work / PUBLISHER / "config/openysm_showcase_client-client.toml").is_file(), "New client TOML missing")
    assert (signals / "legacy-world-state").read_text() == "preserved"
    assert (work / "server/config/openysm_showcase/custom/split-migration-sentinel.txt").read_text() == "server"
    server_root = work / "server/config/openysm_showcase_server"
    assert (server_root / "public-models").is_dir()
    blacklist = server_root / "blacklist.txt"
    require(blacklist.is_file() and not blacklist.is_symlink(), "Server did not create a regular bundled model blacklist")
    for role in (PUBLISHER, *VIEWERS):
        client_root = work / role / "config/openysm_showcase_client"
        assert (client_root / "models/custom").is_dir()
        require(not (client_root / "blacklist.txt").is_dir(), "Client bootstrap created a directory at its blacklist path")
        assert (client_root.parent / "openysm_showcase/custom/split-migration-sentinel.txt").read_text() == role
    note("Client and server roots were created separately. Legacy split-migration sentinels stayed in place and were not imported.")
    fixture_server = work / "server"
    make_model(fixture_server, name="server-reload-fixture", size=32,
               storage="openysm_showcase_server", source_dir="public-models")
    server("catalog-reload add")
    server("catalog-scope added")
    wait("online clients receive the newly added model", lambda: all(
        get(role, "liveCatalogFixture") == "true" for role in (PUBLISHER, *VIEWERS)))
    added = fixture_server / "config/openysm_showcase_server/public-models/server-reload-fixture"
    removed = work / "removed-server-reload-fixture"
    require(added.resolve(strict=True) == added and added.is_relative_to(work) and not removed.exists(),
            "Server reload fixture removal target is not isolated")
    added.rename(removed)
    server("catalog-reload remove")
    server("catalog-scope removed")
    wait("online clients drop the removed model", lambda: all(
        get(role, "liveCatalogFixture") == "false" for role in (PUBLISHER, *VIEWERS)))
    require((server_root / "authorized-models/server-auth-fixture/main.json").is_file(),
            "The ignored server model source was altered or removed")
    require((work / PUBLISHER / "config/openysm_showcase_client/models/authorized/retired-client-fixture/main.json").is_file(),
            "The ignored client model source was altered or removed")
    require(all(not (work / role / "config/openysm_showcase_client/models/authorized").exists() for role in VIEWERS),
            "A fresh client still creates the retired directory")
    require(get(PUBLISHER, "retiredClientModel") == "false", "The old client directory still contributes a model")
    note("The public catalog reload still updates all clients. The retired authorization command and its models are absent, and both old sources remain on disk.")
    server("stage")
    if args.bundled_models:
        server("experience-near bundled")
        public_mode(PUBLISHER, "bundled")
        client(PUBLISHER, "motion-camera bundled")
        peers = (PUBLISHER, *VIEWERS)
        measured = []
        try:
            wait("Public default is submitted on every client before anyone selects a model", lambda: all(
                get(role, "publisherKind") == "DEFAULT" and get(role, "worldDrawCurrent") == "true"
                and get(role, "worldDrawModel") == get(role, "defaultModel") for role in peers))
        except Exception:
            keys = ("publisherKind", "publisherModel", "defaultModel", "worldDrawCurrent", "worldDrawModel",
                    "publisherBoundModel", "publisherModelReady", "inLevel")
            note(str({role: {key: get(role, key) for key in keys} for role in peers}))
            raise
        note("Switching to Public without selecting a model submitted the server default on the owner and both observers.")
        if args.model_motion:
            def flying(role):
                return get(role, "publisherFlying") == "true"

            server("motion-flight true")
            try:
                wait("the owner starts creative flight", lambda: get(PUBLISHER, "publisherFlying") == "true", 12)
                wait("both observers receive the creative flight state", lambda: all(
                     get(role, "publisherFlying") == "true" for role in VIEWERS), 10)
            except RuntimeError:
                for role in peers:
                    note(f"Flight on {role}: bit={get(role, 'publisherFlying')}, main={get(role, 'motionMain')}")
                raise
            server("far")
            wait("ViewerA stops tracking the hovering player", lambda: not get("ViewerA", "publisherFlying"))
            server("motion-flight-retrack")
            wait("a retracking observer gets the existing flight state", lambda: flying("ViewerA"))
            server("motion-flight false")
            wait("landing clears the animation's flight input on all peers", lambda: all(
                 get(role, "publisherFlying") == "false" for role in peers))
            server("experience-near flight-finished")
            note("The creative-flight animation input was true on the owner and both observers, survived retracking, and reset on landing.")
        for path, expected_texture, width in (
                ("1_alex", "minecraft:textures/entity/player/slim/alex.png", 3),
                ("2_steve", "minecraft:textures/entity/player/wide/steve.png", 4)):
            client(PUBLISHER, f"model-menu {path}")
            client(PUBLISHER, f"misc-folder {path}")
            client(PUBLISHER, f"misc-pick {path}")
            client(PUBLISHER, f"menu-close {path}")
            model_id = "//openysm-builtin/misc/" + path
            def bound(role):
                report = state(role)
                return (report.get("publisherKind") == "DIRECTORY" and report.get("publisherModel") == model_id
                        and report.get("worldDrawCurrent") == "true" and report.get("worldDrawModel") == model_id)
            try:
                wait(f"all clients submit {path} in the world", lambda: all(map(bound, peers)))
            except RuntimeError:
                keys = ("publisherKind", "publisherModel", "worldDrawCurrent", "worldDrawModel", "inLevel", "clientStatus")
                note(str({role: {key: get(role, key) for key in keys} for role in peers}))
                raise
            for role in peers:
                report = state(role)
                actual = report.get("worldSubmittedTexture")
                geometry = float(report.get("worldForearmWidth", "nan"))
                note(f"{role}: {path}, submitted forearm={geometry:.4f}px, texture={actual}.")
                measured.append((role, path, geometry, actual, width, expected_texture))
                require(report.get("offers") == report.get("up") == report.get("pulls") == report.get("down") == "0",
                        "A bundled model transferred a LOOK body")
            if args.evidence_dir:
                client("ViewerA", f"inspect-screenshot bundled-{path}")
                wait(f"capture actual {path} from an observer", lambda: (signals / f"inspection-bundled-{path}.png").is_file())
        require(all(abs(actual_width - width) < .01 and actual_texture == texture
                    for _, _, actual_width, actual_texture, width, texture in measured),
                "Bundled model body mismatch: " + str(measured))

        for role in peers:
            client(role, "bundled-skin wide")
        wait("the selected Steve uses a compatible skin provider on every peer", lambda: all(
             get(role, "worldSubmittedTexture") == "openysm_showcase:builtin/misc/2_steve/textures/tartaric_acid.png"
             for role in peers))
        client(PUBLISHER, "model-menu incompatible-skin")
        client(PUBLISHER, "misc-folder incompatible-skin")
        client(PUBLISHER, "misc-pick 1_alex")
        client(PUBLISHER, "menu-close incompatible-skin")
        wait("Alex retains its slim geometry and uses its default for a wide skin", lambda: all(
             get(role, "worldDrawModel") == "//openysm-builtin/misc/1_alex"
             and get(role, "worldSubmittedTexture") == "minecraft:textures/entity/player/slim/alex.png" for role in peers))
        for role in peers:
            client(role, "bundled-skin slim")
        wait("the selected Alex uses a compatible skin provider on every peer", lambda: all(
             get(role, "worldSubmittedTexture") == "openysm_showcase:builtin/misc/1_alex/textures/gsl.png" for role in peers))
        note("Compatible slim and wide skin-provider results were used on the selected geometry. A wide skin selected with Alex used the matching slim default instead.")
        for role in peers:
            client(role, "bundled-skin default")
        restart(PUBLISHER, suffix="-bundled-restart")
        client(PUBLISHER, "motion-camera bundled-restart")
        server("experience-near bundled-restart")
        wait("the owner reconnects and renders the saved Alex selection on all peers", lambda: all(
             get(role, "publisherKind") == "DIRECTORY" and get(role, "publisherModel") == "//openysm-builtin/misc/1_alex"
             and get(role, "worldDrawCurrent") == "true" and get(role, "worldDrawModel") == "//openysm-builtin/misc/1_alex"
             and get(role, "worldSubmittedTexture") == "minecraft:textures/entity/player/slim/alex.png"
             for role in peers))
        require(all(get(role, "offers") == get(role, "up") == get(role, "pulls") == get(role, "down") == "0" for role in peers),
                "Bundled skin or reconnect used a body transfer")
        note("A fresh owner JVM restored Alex on both peers without any LOOK packaging or transfer.")

        def explicit_default(texture):
            return all(get(role, "publisherKind") == "DIRECTORY" and get(role, "publisherModel") == "default"
                       and get(role, "publisherTexture") == texture and get(role, "worldDrawCurrent") == "true"
                       and get(role, "worldDrawModel") == "default" and get(role, "worldDrawTexture") == texture
                       and get(role, "worldDrawTextureMatches") == "true" for role in peers)

        client(PUBLISHER, "model-menu explicit-default")
        client(PUBLISHER, "experience-pick builtin-default")
        client(PUBLISHER, "menu-close explicit-default")
        wait("default card renders explicitly or reports rejection", lambda:
             explicit_default("default") or get(PUBLISHER, "clientStatus") == "directory_denied")
        require(explicit_default("default"), "Default card: " + get(PUBLISHER, "clientStatus"))
        client(PUBLISHER, "model-menu default-texture")
        client(PUBLISHER, "experience-textures default-texture")
        client(PUBLISHER, "experience-texture blue")
        client(PUBLISHER, "menu-close default-texture")
        wait("the built-in default's blue texture renders on owner and observers", lambda: explicit_default("blue"))
        restart(PUBLISHER, suffix="-explicit-default-restart")
        client(PUBLISHER, "motion-camera explicit-default-restart")
        server("experience-near explicit-default-restart")
        wait("explicit default and blue texture restore after a fresh client JVM", lambda: explicit_default("blue"))
        client(PUBLISHER, "builtin-invalid-texture")
        wait("invalid texture is rejected without replacing the already rendered blue texture", lambda:
             get(PUBLISHER, "clientStatus") == "directory_denied" and explicit_default("blue"))
        require(all(get(role, "offers") == get(role, "up") == get(role, "pulls") == get(role, "down") == "0" for role in peers),
                "Built-in default requested or transferred a LOOK body")
        note("Clicking the default card switched from Alex, changed to blue, and restored on reconnect with no LOOK body transfer; an invalid texture was refused.")
        return
    server("op")
    wait("ViewerB can manage saved looks", lambda: get("ViewerB", "operator") == "true")

    scope, address = (get(PUBLISHER, key) for key in ("serverScope", "serverAddress"))
    require(scope and address == (signals / "server-ready").read_text(), "Unexpected scope or configured address")
    public_mode(PUBLISHER, "first-look")
    client(PUBLISHER, "model-menu first-look")
    wait("local model card has loaded", lambda: get(PUBLISHER, "ownCardReady") == "true")
    client(PUBLISHER, "experience-pick local first-look")
    wait("initial model card publishes the validated staged body", lambda: get(PUBLISHER, "publisherKind") == "CUSTOM"
         and get(PUBLISHER, "ownModelReady") == "true")
    uploaded = state(PUBLISHER)
    digest, size = uploaded["publisherSha"], int(uploaded["publisherBytes"])
    require(len(digest) == 64 and size > 4 << 20, f"Fixture needs a >4 MiB staged body, got {size}")
    require(publication_work() == (1, 1, size), "First publish did not pack and upload one exact body")
    texture = "surface" if uploaded["ownTexture"] == "accent" else "accent"
    client(PUBLISHER, "experience-textures first-look")
    client(PUBLISHER, f"experience-texture {texture}")
    wait("ordinary texture grid choice is acknowledged", lambda: get(PUBLISHER, "publisherTexture") == texture
         and get(PUBLISHER, "ownTexture") == texture)
    client(PUBLISHER, "model-menu repeat-look")
    client(PUBLISHER, "experience-pick local repeat-look")
    client(PUBLISHER, "menu-close repeat-look")
    require(get(PUBLISHER, "publisherTexture") == texture and publication_work() == (1, 1, size),
            "Repeat click on the real model card replaced the selected texture or restarted publication")
    note(f"The actual model and texture controls published a {size}-byte body with nondefault texture {texture}.")

    def owner_bound():
        owner = state(PUBLISHER)
        return (owner.get("publisherKind") == "CUSTOM" and owner.get("publisherSha") == digest
                and owner.get("publisherTexture") == texture and owner.get("ownTexture") == texture
                and owner.get("ownModelReady") == "true")

    def observers_bound():
        return all(report.get("publisherSha") == digest and report.get("publisherDrawnTexture") == texture
                   for report in map(state, VIEWERS))

    if args.picker_refresh:
        editor = work / PUBLISHER
        client(PUBLISHER, "model-menu refresh")
        wait("refresh is available in the ordinary Y model picker", lambda: get(PUBLISHER, "refreshControlReady") == "true")
        require(get(PUBLISHER, "refreshCard") == "false", "Test model was already in the picker")
        make_model(editor, name="refresh-fixture", size=24, storage="openysm_showcase_client")
        client(PUBLISHER, "refresh-models add")
        wait("new model card appears in the same open screen", lambda:
             get(PUBLISHER, "refreshCard") == "true" and get(PUBLISHER, "refreshControlReady") == "true")
        added = editor / "config/openysm_showcase_client/models/custom/refresh-fixture"
        target = work / "removed-refresh-fixture"
        require(added.resolve(strict=True) == added and added.is_relative_to(work) and not target.exists(),
                "Fixture removal target is not isolated")
        added.rename(target)
        client(PUBLISHER, "refresh-models remove")
        wait("deleted card leaves the same open picker", lambda:
             get(PUBLISHER, "refreshCard") == "false" and get(PUBLISHER, "refreshControlReady") == "true")
        before = get(PUBLISHER, "refreshPickerSource")
        require(before and get(PUBLISHER, "refreshAppliedSource") == before,
                "The original local source was not bound before the same-path edit")
        source = editor / "config/openysm_showcase_client/models/custom/showcase-fixture/main.json"
        original = source.read_bytes()
        geometry = json.loads(original)
        geometry["minecraft:geometry"][0]["bones"][0]["cubes"][0]["size"][0] = 7
        source.write_text(json.dumps(geometry), encoding="utf-8")
        client(PUBLISHER, "refresh-models edited")
        wait("same-path import changes on refresh", lambda: get(PUBLISHER, "refreshPickerSource") != before
             and get(PUBLISHER, "refreshControlReady") == "true")
        require(get(PUBLISHER, "refreshAppliedSource") == before and owner_bound()
                and publication_work() == (1, 1, size), "Rescan replaced or uploaded the already applied appearance")
        source.write_bytes(original)
        client(PUBLISHER, "refresh-models restored")
        wait("the next refresh sees the restored source", lambda: get(PUBLISHER, "refreshPickerSource") == before
             and get(PUBLISHER, "refreshControlReady") == "true")
        client(PUBLISHER, "menu-close refresh")
        note("The live picker found added, removed and edited files. The active model and texture kept their original digest, with zero new packing or upload.")

    def verify_inspection():
        staff, private = "ViewerB", "ViewerA"
        client(private, "model-menu private-look")
        wait("private local card is ready", lambda: get(private, "privateCardReady") == "true")
        require(get(private, "adminEntry") == "false", "Non-OP saw the server management entry")
        client(private, "experience-pick private")
        wait("ordinary picker applies private local model", lambda: get(private, "ownModel") == "private-fixture"
             and get(private, "ownModelReady") == "true")
        client(staff, "model-menu inspection")
        client(staff, "admin-open inspection")
        wait("the roster includes only the saved custom model across dimensions", lambda:
             get(staff, "roster") == "Publisher:true:CUSTOM:showcase-fixture")
        require(get(staff, "inLevel") == "false" and get(staff, "publisherKind") == "NONE"
                and get(staff, "pulls") == get(staff, "down") == "0", "Roster downloaded an unselected model")

        def preview_matches(kind, model, name):
            report = state(staff)
            return (report.get("inspectionKind") == kind and report.get("inspectionModel") == model
                    and report.get("previewTexture") == name and bool(report.get("previewAvatar"))
                    and report.get("previewAvatar") != report.get("inspectionOwner"))

        client(private, "look-menu vanilla-look")
        client(private, "look-mode vanilla")
        wait("ViewerA switches to Vanilla", lambda: get(private, "clientMode") == "VANILLA")
        client(private, "look-mode public")
        client(private, "look-confirm inspection-default")
        wait("ViewerA switches to its public default", lambda: get(private, "viewerAKind") == "DEFAULT")
        previous_page = int(get(staff, "managerAcceptedId"))
        client(staff, "admin-refresh default")
        wait("default and local players are still absent from the renewed roster", lambda:
             int(get(staff, "managerAcceptedId")) > previous_page
             and get(staff, "roster") == "Publisher:true:CUSTOM:showcase-fixture")
        client(private, "model-menu directory-look")
        require(get(private, "operator") == "false" and get(private, "directoryFixtureReady") == "false",
                "Expected a cold directory card and ordinary player")
        client(private, "experience-pick directory apply")
        wait("the directory choice is confirmed on the first click", lambda: get(private, "viewerAKind") == "DIRECTORY"
             and get(private, "viewerAModel") == "directory-fixture" and bool(get(private, "viewerATexture")))
        # The star button reads the applied player model, which can lag the directory acknowledgement.
        wait("the selected directory model is ready to bookmark", lambda:
             get(private, "ownModel") == "directory-fixture" and get(private, "ownModelReady") == "true")
        client(private, "model-menu directory-favorite")
        client(private, "toggle-favorite directory-add")
        wait("the real star button bookmarks the directory card", lambda: get(private, "favoriteDirectoryFixture") == "true")
        client(private, "toggle-favorite directory-remove")
        wait("the real star button removes the directory bookmark", lambda: get(private, "favoriteDirectoryFixture") == "false")
        note("The real star button added and removed the selected directory model bookmark.")
        client(staff, "admin-refresh directory")
        wait("saved custom and directory models are listed", lambda:
             set(get(staff, "roster").split(",")) == {"Publisher:true:CUSTOM:showcase-fixture",
                                                       "ViewerA:true:DIRECTORY:directory-fixture"})
        client(staff, "inspect-row ViewerA directory")
        wait("selected directory model and texture render on a detached avatar", lambda:
             preview_matches("DIRECTORY", "directory-fixture", get(private, "viewerATexture")))
        require(get(staff, "pulls") == get(staff, "down") == "0" and get(private, "offers") == get(private, "up") == "0",
                "A directory preview used a Showcase upload or body transfer")
        client(private, "model-menu bundled")
        client(private, "misc-folder")
        wait("bundled card's asynchronous assembly is loaded", lambda: get(private, "bundledBoyReady") == "true")
        client(private, "misc-pick")
        builtin = "//openysm-builtin/misc/3_default_boy"
        wait("all clients receive the bundled model identity", lambda: all(
             get(role, "viewerAKind") == "DIRECTORY" and get(role, "viewerAModel") == builtin
             for role in (private, staff)))
        wait("ordinary picker applies bundled model", lambda: get(private, "ownModel") == "misc/3_default_boy"
             and get(private, "ownModelReady") == "true")
        client(staff, "admin-refresh bundled")
        wait("the roster now lists the bundled look", lambda: f"ViewerA:true:DIRECTORY:{builtin}" in get(staff, "roster"))
        client(staff, "inspect-row ViewerA bundled")
        wait("administrator renders the local bundled model without a Showcase body", lambda:
             preview_matches("DIRECTORY", builtin, get(private, "viewerATexture")))
        require(get(staff, "pulls") == get(staff, "down") == "0" and get(private, "offers") == get(private, "up") == "0",
                "A bundled model incorrectly used upload or pull traffic")
        client(private, "menu-close inspection-directory")
        note("An ordinary player applied a cold directory model on the first click. The Misc folder contained exactly four bundled tiles; applying and inspecting the bundled model sent no Showcase package.")

        before_pull = int(get(staff, "inspectionPulls"))
        client(staff, "inspection-memory-budget 1")
        client(staff, "inspect-row Publisher budget-blocked")
        wait("the cold preview reports that the local memory budget is too small", lambda:
             get(staff, "inspectionStatus") == "model_memory_limit")
        require(int(get(staff, "inspectionPulls")) == before_pull and get(staff, "previewModel") == "false",
                "The over-budget preview started a pull or bound a model")
        client(staff, "admin-close budget-blocked")
        client(staff, "inspection-memory-budget 30")
        client(staff, "admin-open after-budget")
        wait("the OP roster reloads after the memory limit probe", lambda: "Publisher:true:CUSTOM:" in get(staff, "roster"))
        note("A 1 MB client budget reported the exact OP preview block immediately without downloading the model.")

        before_stop = int(get(staff, "inspectionStops"))
        client(staff, "inspect-cancel-on-pull Publisher")
        wait("closing a cold selected custom preview cancels its live inspection", lambda:
             get(staff, "adminScreen") == "false" and get(staff, "inspectionActive") == "false"
             and int(get(staff, "inspectionPulls")) > 0 and int(get(staff, "inspectionStops")) > before_stop)
        require(int(get(staff, "down")) < size, "Closed cold inspection already accepted a complete body")
        client(staff, "admin-open custom-retry")
        wait("roster is available after reopening", lambda: "Publisher:true:CUSTOM:" in get(staff, "roster"))
        cold_started = time.monotonic()
        client(staff, "inspect-row Publisher custom")
        wait("OP renders the inspected custom model and exact texture in a detached preview", lambda:
             preview_matches("CUSTOM", "showcase-fixture", texture) and get(staff, "previewModel") == "true")
        note(f"Cold cross-dimension OP preview rendered the {size}-byte approved LOOK in {time.monotonic() - cold_started:.2f}s.")
        require(get(staff, "inLevel") == "false" and get(staff, "publisherKind") == "NONE"
                and get(staff, "pulls") == get(staff, "inspectionPulls"), "Custom preview used ordinary world tracking")
        yaw = get(staff, "previewYaw")
        client(staff, "inspect-rotate custom")
        wait("drag changes yaw of the submitted preview", lambda: get(staff, "previewYaw") != yaw)
        client(staff, "inspect-screenshot custom")
        wait("screenshot of the detached custom preview", lambda: (signals / "screenshot-ViewerB").is_file())
        server("deop while-inspecting")
        wait("permission loss clears selection and the roster in the open admin screen", lambda:
             get(staff, "operator") == "false" and get(staff, "adminScreen") == "true"
             and get(staff, "inspectionActive") == "false" and get(staff, "previewAvatar") == "" and get(staff, "roster") == "")
        client(staff, "admin-close deopped")
        client(staff, "menu-close inspection-complete")
        note("Cold cross-dimension preview used only inspection-bound pulls, cancelled on close, rotated the detached custom avatar, and cleared access on demotion.")


    verify_inspection()

    server("experience-near initial")
    wait("both observers actually bind the selected texture", observers_bound)
    action = "experience-rejoin same-address"
    joined = signals / "joined-Publisher"
    joined.unlink()
    client(PUBLISHER, action)
    wait("server releases the disconnected Publisher", lambda: "Publisher" not in (signals / "server-presence").read_text().split())
    marker(signals, "settings-reconnect-Publisher", action)
    wait("Publisher reenters the original server in the same JVM", joined.is_file)
    wait("same-JVM owner restores the applied look", lambda: get(PUBLISHER, "connections") == "2" and owner_bound())
    rejoined = state(PUBLISHER)
    require((rejoined["serverScope"], rejoined["serverAddress"]) == (scope, address), "Reconnect scope changed")
    note(f"Same-address reconnect work (packs, offers, bytes) {publication_work()} from (1, 1, {size}); "
         f"pending ticks {rejoined['pendingRestoreTicks']}, exact source ready ticks {rejoined['pendingSourceTicks']}, "
         f"initial pending model {rejoined['firstPendingModel']!r}.")
    require(publication_work() == (1, 1, size), "Same-server reconnect repacked or reuploaded a saved appearance")
    require(rejoined["ownModelLocal"] == "true", "Unchanged source was not bound to the restored owner")
    wait("restore status finishes after an exact local source was bound", lambda:
         get(PUBLISHER, "clientStatus") == "published" and owner_bound())
    server("experience-near after-rejoin")
    wait("both observers see the same look after rejoin", observers_bound)
    server("op-publisher own-preview")
    wait("publisher can open the OP roster", lambda: get(PUBLISHER, "operator") == "true")
    client(PUBLISHER, "model-menu own-preview")
    client(PUBLISHER, "admin-open own-preview")
    wait("publisher can see their approved appearance row", lambda: "Publisher:true:CUSTOM:" in get(PUBLISHER, "roster"))
    downloads = (get(PUBLISHER, "pulls"), get(PUBLISHER, "down"))
    started = time.monotonic()
    client(PUBLISHER, "inspect-row Publisher own-preview")
    wait("the authorized own preview reuses its exact bound local model", lambda:
         get(PUBLISHER, "inspectionKind") == "CUSTOM" and get(PUBLISHER, "previewModel") == "true")
    require((get(PUBLISHER, "pulls"), get(PUBLISHER, "down")) == downloads,
            "Own preview pulled a model already bound from the exact local source")
    note(f"OP own preview was ready in {time.monotonic() - started:.2f}s with zero additional pulls or body bytes.")
    client(PUBLISHER, "admin-close own-preview")
    client(PUBLISHER, "menu-close own-preview")
    server("deop-publisher own-preview")

    def draws_public(role):
        report = state(role)
        return (report.get("worldDrawCurrent") == "true" and report.get("publisherEntityInView") == "true"
                and report.get("worldDrawModel") == f"showcase:{digest}" and report.get("worldDrawTexture") == texture
                and report.get("worldDrawTextureMatches") == "true")

    # A warm body must stay leased to the same tracked entity while it is outside both cameras.
    for role in VIEWERS:
        client(role, f"expect-world-look {digest} {texture}")
    wait("both viewers submit the current warm appearance", lambda: all(map(draws_public, VIEWERS)))
    warm_before = {role: state(role) for role in VIEWERS}
    server("away warm-appearance")
    wait("both observers face away without leaving the tracked level", lambda: all(
        abs(float(get(role, "viewerYaw") or 0)) >= 135 and get(role, "publisherKind") == "CUSTOM"
        and get(role, "publisherEntityInView") == "true" for role in VIEWERS))
    settle = {role: int(get(role, "clock")) + 5 for role in VIEWERS}
    wait("camera turn settles", lambda: all(int(get(role, "clock")) >= settle[role] for role in VIEWERS))
    away = {role: state(role) for role in VIEWERS}
    wait("same tracked entity stays outside both cameras for 145 ticks", lambda: all(
        int(get(role, "clock")) >= int(away[role]["clock"]) + 145 for role in VIEWERS))
    offscreen = {role: state(role) for role in VIEWERS}
    for role in VIEWERS:
        require(offscreen[role]["worldDrawCount"] == away[role]["worldDrawCount"]
                and offscreen[role]["publisherEntityInView"] == "true", f"{role} did not actually stop drawing the tracked publisher")
        note(f"{role}: warm body after 145 offscreen ticks, assembly={offscreen[role]['publisherAssembly']}, bound={offscreen[role]['publisherBoundModel']}.")
    server("experience-near warm-return")
    wait("both viewers return and submit the warm appearance for 20 frames", lambda: all(
        draws_public(role) and int(get(role, "worldDrawCount")) >= int(away[role]["worldDrawCount"]) + 20 for role in VIEWERS))
    returned = {role: state(role) for role in VIEWERS}
    failures = []
    for role in VIEWERS:
        before, hidden, after = warm_before[role], offscreen[role], returned[role]
        same_body = before["publisherAssemblyIdentity"] == hidden["publisherAssemblyIdentity"] == after["publisherAssemblyIdentity"]
        missed = int(after["worldDrawMismatches"]) - int(away[role]["worldDrawMismatches"])
        note(f"{role}: warm return, same assembly={same_body}, mismatched frames={missed}, additional pulls={int(after['pulls'])-int(before['pulls'])}.")
        if not (same_body and hidden["publisherAssembly"] == "true" and hidden["publisherBoundModel"] == f"showcase:{digest}"
                and after["worldDrawInstance"] == before["worldDrawInstance"] and missed == 0
                and after["pulls"] == before["pulls"] and after["down"] == before["down"]):
            failures.append(role)
    require(not failures, f"Warm appearance was detached, reassembled, or drew a fallback after camera return: {failures}")
    note("Both tracked observers retained the same decoded player body across camera return without another pull or default frame.")

    def respawn(role, stage, check_death=None):
        old = int(get(role, "playerInstances"))
        server(f"experience-kill {role} {stage}")
        wait(f"{role} vanilla death screen", lambda: get(role, "deathScreen") == "true")
        if check_death is not None:
            check_death()
        wait("the vanilla Respawn button is enabled", lambda: get(role, "canRespawn") == "true")
        client(role, f"experience-respawn {stage}")
        wait(f"vanilla Respawn replaced {role}", lambda: int(get(role, "playerInstances")) > old)

    server("experience-spawnpoint Publisher 0 81 0 in-view")
    client(PUBLISHER, "play extra2 before-death")
    wait("both observers draw the ongoing looping action", lambda:
         all(draws_public(role) and get(role, "publisherAction") == get(role, "worldDrawAction") == "extra2"
             and get(role, "publisherActionEnd") == "-1" for role in VIEWERS))
    for changed in ("surface", texture):
        client(PUBLISHER, f"experience-action-texture {changed}")
        wait(f"all peers receive texture {changed} on the current appearance", lambda:
             get(PUBLISHER, "ownTexture") == changed
             and all(get(role, "worldDrawTexture") == changed for role in VIEWERS))
        require(get(PUBLISHER, "publisherSwitching") == "true"
                and all(get(role, "worldDrawAction") == "extra2" for role in VIEWERS),
                "Changing only the texture discarded the owner's active action")
    note("Changing only the texture kept the looping action active on the owner and both observers.")
    for role in VIEWERS:
        client(role, f"expect-world-look {digest} {texture}")
    wait("both observers submit the selected appearance before death", lambda: all(map(draws_public, VIEWERS)))
    views_before = {role: state(role) for role in VIEWERS}

    death_revisions = {}

    def verify_dying():
        wait("both observers draw the dying owner's custom model with the action cleared", lambda:
             all(draws_public(role) and get(role, "worldDrawDying") == "true"
                 and not get(role, "publisherAction") and not get(role, "worldDrawAction")
                 and int(get(role, "publisherRevision")) > int(views_before[role]["publisherRevision"]) for role in VIEWERS))
        death_revisions.update((role, get(role, "publisherRevision")) for role in VIEWERS)
        client(PUBLISHER, "death-action extra2")

    respawn(PUBLISHER, "in-view", verify_dying)
    wait("the recreated local player retains its approved look", owner_bound)
    wait("both observers render the actual replacement in view without repositioning", lambda:
         all(draws_public(role) and int(get(role, "worldDrawInstance")) > int(views_before[role]["worldDrawInstance"])
             for role in VIEWERS))
    first_actions = tuple(get(role, "worldDrawFirstAction") for role in VIEWERS)
    current_actions = tuple(get(role, "worldDrawAction") for role in VIEWERS)
    published_actions = tuple(get(role, "publisherAction") for role in VIEWERS)
    note(f"Looping action after respawn (ViewerA, ViewerB): first={first_actions}, drawn={current_actions}, published={published_actions}.")
    require(first_actions == current_actions == published_actions == ("", ""),
            "The previous life's looping action reached the new player entity")
    for role in VIEWERS:
        require(get(role, "publisherRevision") == death_revisions[role], "Respawn changed the appearance revision again")
    require(publication_work() == (1, 1, size), "Death or respawn resubmitted the appearance")
    note("Both stationary observers drew the approved model and texture through death and the replacement entity, without a teleport or new publication.")
    respawn_draws = {role: int(get(role, "worldDrawCount")) for role in VIEWERS}
    wait("both viewers sustain the recreated player's model", lambda:
         all(draws_public(role) and int(get(role, "worldDrawCount")) >= respawn_draws[role] + 20 for role in VIEWERS))
    mismatches = tuple(int(get(role, "worldDrawMismatches")) - int(views_before[role]["worldDrawMismatches"])
                       for role in VIEWERS)
    require(mismatches == (0, 0), f"Warm respawn submitted a wrong model or skipped body geometry: {mismatches}")
    note(f"Near-respawn mismatched body attempts on ViewerA and ViewerB: {mismatches} across death and 20+ sustained draws after respawn.")
    require(all(not get(role, "worldDrawAction") for role in VIEWERS), "A previous action appeared after the first frame")

    client(PUBLISHER, "play extra0 after-respawn")
    wait("a fresh finite action plays on the respawned owner", lambda:
         all(draws_public(role) and get(role, "worldDrawAction") == "extra0"
             and int(get(role, "publisherActionEnd")) > 0 for role in VIEWERS))

    server("experience-spawnpoint ViewerA 0 81 -4 observer")
    observer_draws = int(get("ViewerA", "worldDrawCount"))
    respawn("ViewerA", "observer")
    wait("the respawned observer sees the living publisher's ongoing action", lambda:
         draws_public("ViewerA") and int(get("ViewerA", "worldDrawCount")) > observer_draws
         and get("ViewerA", "worldDrawAction") == "extra0")
    note("The respawned owner could play a new finite action. The observer's own death left that living player's action active.")

    server("experience-distant-viewer prepare")
    wait("out-of-range viewer loses its world appearance reference", lambda:
         get("ViewerB", "publisherKind") == "NONE" and get("ViewerB", "publisherEntityInView") == "false")
    distant_down = get("ViewerB", "down")
    revision = get(PUBLISHER, "publisherRevision")
    # Hold one ordinary download open even though the viewer already has the model cached.
    client("ViewerA", f"pull {CANCEL_PULL_ID} {revision}")
    wait("near observer receives the first download window before tracking loss", lambda:
         get("ViewerA", "cancelParts") == "8")
    losing_down = get("ViewerA", "down")
    losing_pulls = get("ViewerA", "pulls")
    server("experience-spawnpoint Publisher 192 81 0 distant")
    require(get("ViewerA", "worldDrawAction") == "extra0", "The finite action ended before the second death")
    respawn(PUBLISHER, "distant")
    wait("stationary distant viewer sees the owner at the other spawn point", lambda: draws_public("ViewerB"))
    require(get("ViewerB", "worldDrawFirstAction") == get("ViewerB", "publisherAction") == "",
            "The finite action appeared on the owner at the distant respawn point")
    wait("the original viewer loses its pairing when the owner respawns outside range", lambda:
         get("ViewerA", "publisherKind") == "NONE" and get("ViewerA", "publisherEntityInView") == "false")
    wait("death invalidates the old appearance revision and its active transfer", lambda:
         get("ViewerA", "failedId") == str(CANCEL_PULL_ID) and get("ViewerA", "failedStatus") == "stale")
    client("ViewerA", f"ack {8 * 24 * 1024} after-distant")
    current_revision = get("ViewerB", "publisherRevision")
    client("ViewerA", f"pull 1000002 {current_revision} after-distant")
    wait("server rejects a new pull for the now untracked owner", lambda:
         get("ViewerA", "failedId") == "1000002" and get("ViewerA", "failedStatus") == "not_tracking")
    require(get("ViewerA", "down") == losing_down and int(get("ViewerA", "pulls")) == int(losing_pulls) + 1
            and get("ViewerA", "publisherAssembly") == "false", "The old pairing still delivered or requested a model")
    require(get("ViewerB", "down") == distant_down, "Returning to a previously seen body downloaded it again")
    server("experience-near range-return")
    wait("return to view reloads both authorized renderers", lambda: all(map(draws_public, VIEWERS)))
    require(publication_work() == (1, 1, size), "A spawn outside the original tracking radius changed the publication")
    note("Distant respawn stopped the old viewer's in-flight transfer and rejected both late credit and a new pull. The viewer at the new spawn reused its cached body.")

    server("experience-dimension owner")
    wait("cross-dimension movement rebinds the owner's applied model", lambda:
         get(PUBLISHER, "dimension") == "minecraft:the_nether" and get(PUBLISHER, "connections") == "2" and owner_bound())
    wait("both observers drop the out-of-dimension owner", lambda:
         all(get(role, "publisherKind") == "NONE" and not get(role, "publisherDrawnTexture") for role in VIEWERS))
    server("experience-near dimension-return")
    wait("both observers bind the same look after the owner returns", lambda: owner_bound() and observers_bound())
    require(publication_work() == (1, 1, size), "Changing dimensions resubmitted the appearance")
    note("The owner's model and texture survived a Nether transfer and return, with no new packing or upload.")

    restart(PUBLISHER, suffix="-experience-restarted")
    wait("fresh Publisher JVM renders the saved appearance", owner_bound)
    require(publication_work() == (0, 0, 0), "Publisher restarted by repacking or resending body bytes")
    server("experience-near jvm-restart")
    wait("both observers see the same look after Publisher JVM restart", observers_bound)
    note("A fresh client JVM recovered the same appearance with zero packs, upload offers, or upload bytes.")

    def edit_model():
        source = work / PUBLISHER / "config/openysm_showcase_client/models/custom/showcase-fixture/main.json"
        model = json.loads(source.read_text(encoding="utf-8"))
        model["minecraft:geometry"][0]["bones"][0]["cubes"][0]["size"][0] = 7
        source.write_text(json.dumps(model), encoding="utf-8")

    restart(PUBLISHER, edit_model, suffix="-experience-changed-source")
    wait("owner binds the approved runtime when its local source changes", lambda:
         owner_bound() and get(PUBLISHER, "ownTransient") == "true" and get(PUBLISHER, "ownModelLocal") == "false")
    require(publication_work() == (0, 0, 0), "Automatic restore sent a changed local source")
    note("After the same-named local source changed, the owner rendered the approved retained body and uploaded zero bytes.")

    client(PUBLISHER, "model-menu retained-texture")
    client(PUBLISHER, "experience-textures retained-texture")
    texture = "surface" if texture == "accent" else "accent"
    client(PUBLISHER, f"experience-texture {texture}")
    wait("ordinary texture grid applies and confirms a new texture on the retained runtime", owner_bound)
    client(PUBLISHER, "menu-close retained-texture")
    server("experience-near retained-texture")
    wait("observers bind the new texture on the same approved body", observers_bound)
    restart(PUBLISHER, suffix="-experience-retained-texture")
    wait("new texture survives a fresh JVM with the modified local source still present", lambda:
         owner_bound() and get(PUBLISHER, "ownTransient") == "true")
    require(publication_work() == (0, 0, 0), "Changing the retained runtime's texture repacked or reuploaded the body")
    note("The normal texture grid changed the retained appearance, and a fresh JVM restored that texture without reupload.")

    viewer = "ViewerA"
    # The earlier manual pull IDs deliberately exceed ordinary client IDs. Rejoin before
    # testing the normal downloader, keeping the observer's on-disk cache warm.
    restart(viewer, suffix="-experience-cutover")
    server("experience-near cold-replacement")
    wait("the observer submits the existing body before replacement", lambda: draws_public(viewer))
    outlines = []
    for stage in ("standard", "fallback", "glowing"):
        server(f"outline-probe {stage}")
        path = "standard" if stage == "standard" else "fallback"
        wait(f"observer sees {stage} wing path", lambda:
             get(viewer, "wingOutline").startswith(path + ":")
             and (get(viewer, "wingOutline").split(":")[1] != "0") == (stage == "glowing"))
        start = int(get(viewer, "shoulderDraws"))
        wait("the shoulder parrot is actually submitted", lambda: int(get(viewer, "shoulderDraws")) >= start + 5)
        report = state(viewer)
        _, expected, actual = report["wingOutline"].split(":")
        note(f"Outline {stage}: player={expected} wings={actual} parrot={report['shoulderColor']}")
        outlines.append(expected == actual == report["shoulderColor"]
                        and (stage != "glowing" or int(expected) & 0xffffff == 0x55ffff))
    server("outline-probe clear")
    require(all(outlines), "Wings or shoulder parrot did not follow player outline")
    server("attachments")
    wait("old player cart and arrow use the approved assembly", lambda:
         get(viewer, "cartState") == get(viewer, "arrowState") == "remote")
    previous = state(viewer)
    client(viewer, f"cutover-arm showcase:{digest}:{texture}")
    note("The restarted observer decoded the published gray-alpha accent as 0xff808080.")
    client(PUBLISHER, "upload-barrier replacement-fixture")
    client(PUBLISHER, "model-menu cold-replacement")
    wait("the distinct replacement card has loaded", lambda: get(PUBLISHER, "replacementCardReady") == "true")
    client(PUBLISHER, "experience-pick replacement cold-replacement")
    client(PUBLISHER, "menu-close cold-replacement")
    wait("server acknowledges the player selection before offering its new body", lambda: bool(get(PUBLISHER, "heldUploadIntent")))
    wait("observer renders the old player repeatedly while the upload is withheld", lambda:
         int(get(viewer, "worldDrawCount")) >= int(previous["worldDrawCount"]) + 20 and draws_public(viewer))
    require(get(viewer, "publisherSha") == digest and get(viewer, "cutoverWrongFrames") == "0"
            and get(viewer, "heldPullRevision") == "" and owner_bound(),
            "Preparing the player's new upload replaced the existing body")
    note("The player kept the old approved appearance on both sides while the replacement upload was withheld.")
    client(PUBLISHER, "upload-release cold-replacement")
    wait("the new player revision reaches the observer and its cold body request is withheld", lambda:
         get(viewer, "publisherModel") == "replacement-fixture" and get(viewer, "publisherSha") != digest
         and get(viewer, "heldPullRevision") == get(viewer, "publisherRevision"))
    assert_pending_frames(wait, state, viewer, previous["down"])
    wait("both attachments rendered during withheld pull", lambda: all(
        int(get(viewer, key)) >= 20 for key in ("cutoverCartDraws", "cutoverArrowDraws")))
    held = state(viewer)
    note(f"Withheld pull: cart={held['cutoverCartDraws']} arrow={held['cutoverArrowDraws']} "
         f"wrong={held['cutoverAttachmentErrors']} states={held['cartState']}/{held['arrowState']}.")
    require(held["cutoverAttachmentErrors"] == "0", "The old player lost the approved cart or arrow during replacement")
    new_digest = get(viewer, "publisherSha")
    client(viewer, f"cutover-release showcase:{new_digest}:surface")
    try:
        wait("the observer submits at least 20 frames of the new player body", lambda:
             int(get(viewer, "cutoverNewFrames") or 0) >= 20)
    except RuntimeError:
        report = state(viewer)
        note("Player replacement state " + str({key: report.get(key) for key in (
            "publisherTexture", "publisherSha", "publisherAssembly", "publisherBoundModel", "clientStatus",
            "worldDrawModel", "worldDrawTexture", "worldDrawTextureMatches", "heldPullRevision",
            "cutoverWaitingFrames", "cutoverNewFrames", "cutoverWrongFrames", "failedStatus", "down")}))
        raise
    wait("the replacement has no attachment models and releases both overrides", lambda:
         get(viewer, "cartState") == get(viewer, "arrowState") == "vanilla")
    after = state(viewer)
    note(f"Through cold decode: cart={after['cutoverCartDraws']} arrow={after['cutoverArrowDraws']} "
         f"wrong={after['cutoverAttachmentErrors']}; replacement released both overrides.")
    require(after["cutoverAttachmentErrors"] == "0", "Cold player attachment mismatch before assembly availability")
    require(after["worldDrawCurrent"] == "true" and after["worldDrawInstance"] == previous["worldDrawInstance"]
            and after["cutoverWrongFrames"] == "0" and int(after["down"]) > int(previous["down"]),
            f"Player replacement skipped a body, used the wrong texture, or reverted after cutover: {after}")
    note(f"Player replacement kept {after['cutoverWaitingFrames']} observed old-body frames while the pull was held, "
         f"then submitted {after['cutoverNewFrames']} new-body frames on the same tracked entity with zero mismatches.")


def assert_pending_frames(wait, state, observer, downloaded):
    wait("observer attempts enough world draws to evaluate the withheld-body interval", lambda:
         (int(state(observer).get("cutoverWaitingFrames", 0))
          + int(state(observer).get("cutoverWrongFrames", 0))) >= 20)
    report = state(observer)
    require(report["cutoverWrongFrames"] == "0" and report["down"] == downloaded,
            f"Pending replacement submitted a missing or wrong body or downloaded through the barrier: {report}")


def run_scenario(args, work, signals, watch, restart, marker, wait_for):
    steps = []

    def note(message):
        steps.append(message)
        (work / "scenario.txt").write_text("\n".join(steps) + "\n", encoding="utf-8")
        print(message, flush=True)

    def await_state(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def state(role):
        report = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in report.read_text().splitlines()) if report.is_file() else {}

    def get(role, field):
        return state(role).get(field, "")

    def number(role, field):
        return int(get(role, field) or "0")

    def applied(signal, acknowledgement, action):
        marker(signals, signal, action)
        report = signals / acknowledgement
        await_state(f"{signal} {action}", lambda: report.is_file() and report.read_text() == action)

    def client(role, action):
        applied(f"action-{role}", f"applied-{role}", action)

    def server(action):
        applied("server-action", "server-applied", action)

    def custom(role, owner="publisher"):
        return get(role, owner + "Kind") == "CUSTOM"

    def displayed(role):
        report = state(role)
        return (report.get("publisherKind") == "CUSTOM" and report.get("publisherAssembly") == "true"
                and report.get("publisherRendered") == "true")

    def body_files(size, digest):
        candidates = (work / "server").glob("**/openysm_showcase_server/saved-looks/*.look")
        matches = []
        for file in candidates:
            try:
                if file.stat().st_size == size and hashlib.sha256(file.read_bytes()).hexdigest() == digest:
                    matches.append(file)
            except FileNotFoundError:
                # The server can retire a redundant staging file while it is being sampled.
                continue
        return matches

    def quiescent(duration=1.0):
        # A negative wire assertion must span transport and multiple client/server ticks.
        deadline = time.monotonic() + duration
        wait_for("wire observation interval", lambda: time.monotonic() >= deadline, watch, duration + 1)

    await_state("LookProtocol negotiation", lambda: all(get(role, "ready") == "1" for role in (PUBLISHER, *VIEWERS)))
    await_state("generated fixture catalog entries", lambda: all(get(role, "localSource") == "true"
                                                                  for role in (PUBLISHER, "ViewerB")))
    require(all(get(role, "operator") == "false" for role in (PUBLISHER, *VIEWERS)), "Expected non-OP policies")
    require(all(number(role, "maxPacked") == DEFAULT_UPLOAD_BYTES for role in (PUBLISHER, *VIEWERS)),
            "Expected the fresh server to apply only the frame bound")
    require(get(PUBLISHER, "publisherKind") == "NONE" or get(PUBLISHER, "publisherMode") == "LOCAL",
            "A fresh authenticated play session is already published")

    server("stage")
    await_state("both viewers in the Nether", lambda: all(get(role, "dimension") == "minecraft:the_nether"
                                                            and get(role, "inLevel") == "false" for role in VIEWERS))
    client(PUBLISHER, "local")
    client(PUBLISHER, "select local")
    quiescent()
    require(number(PUBLISHER, "offers") == number(PUBLISHER, "up") == 0, "Local selection transferred a model")
    note("LOCAL selection sent zero offers and zero upload bytes.")

    client(PUBLISHER, "public")
    await_state("server's public default", lambda: get(PUBLISHER, "publisherKind") == "DEFAULT"
                and get(PUBLISHER, "publisherModel") == get(PUBLISHER, "defaultModel")
                and get(PUBLISHER, "publisherTexture") == get(PUBLISHER, "defaultTexture"))
    quiescent()
    require(number(PUBLISHER, "offers") == number(PUBLISHER, "up") == 0, "Public mode uploaded the prior local selection")
    note("Entering PUBLIC selected the server's OpenYSM default and sent no model body.")

    normal = "ViewerA"
    client(normal, "manage normal")
    await_state("ordinary player is denied a manager page", lambda: get(normal, "managerStatus") == "denied")
    require(number(normal, "rows") == 0, "Ordinary player received management rows")
    client(normal, f"set-cap-raw {LOW_UPLOAD_BYTES} normal")
    await_state("ordinary player's cap request received a reply", lambda: number(normal, "pages") >= 2)
    require(get(normal, "managerStatus") == "denied" and number(PUBLISHER, "maxPacked") == DEFAULT_UPLOAD_BYTES,
            "Ordinary player changed the upload cap")
    client(PUBLISHER, "select public")
    await_state("server-validated publisher appearance", lambda: custom(PUBLISHER))
    size = number(PUBLISHER, "publisherBytes")
    revision = number(PUBLISHER, "publisherRevision")
    digest = get(PUBLISHER, "publisherSha")
    require(size > 8 * 24 * 1024 and len(digest) == 64, f"Expected a multi-window runtime package, got {size} bytes")
    require(number(PUBLISHER, "offers") == 1 and number(PUBLISHER, "up") == size,
            "Explicit selection did not upload exactly one validated model body")
    quiescent()
    require(all(number(role, "pulls") == number(role, "down") == 0 and not custom(role) for role in VIEWERS),
            "Distant viewers got a custom reference or body before tracking")
    note(f"An ordinary player uploaded a validated {size}-byte model under the default policy. Both Nether viewers received zero bytes before tracking.")
    require(get(PUBLISHER, "publisherModel") == "showcase-fixture", "Published label leaked its internal local identity")
    client(PUBLISHER, "select same active model")
    quiescent()
    require(number(PUBLISHER, "publisherRevision") == revision and number(PUBLISHER, "offers") == 1
            and number(PUBLISHER, "up") == size, "Reselecting the same model replaced its publication or uploaded again")
    note("Reselecting the same active local model retained the revision and sent zero additional upload bytes.")

    server("op")
    await_state("ViewerB is promoted", lambda: get("ViewerB", "operator") == "true")
    client("ViewerB", "manage operator")
    await_state("operator sees the saved owner across dimensions", lambda:
                get("ViewerB", "roster") == "Publisher:true:CUSTOM:showcase-fixture"
                and number("ViewerB", "managerCustomRevision") > 0)
    saved_revision = number("ViewerB", "managerCustomRevision")
    server("deop")
    await_state("ViewerB is demoted", lambda: get("ViewerB", "operator") == "false")
    previous_pages = number("ViewerB", "pages")
    client("ViewerB", "manage after-deop")
    client("ViewerB", f"set-cap-raw {LOW_UPLOAD_BYTES} after-deop")
    client("ViewerB", f"revoke {saved_revision} after-deop")
    await_state("all three management probes are rejected after demotion", lambda:
                number("ViewerB", "pages") >= previous_pages + 3 and get("ViewerB", "managerStatus") == "denied")
    require(custom(PUBLISHER) and number(PUBLISHER, "maxPacked") == DEFAULT_UPLOAD_BYTES
            and number("ViewerB", "rows") == 0, "De-opped viewer obtained a listing, revoked the appearance or changed the cap")
    note("Normal peers could not read or reconfigure management. Demotion also blocked revocation on the same connection.")

    server("hide")
    server("near invisible")
    await_state("viewers track a fully invisible publisher", lambda: all(
        custom(role) and get(role, "publisherInvisible") == "true" for role in VIEWERS))
    # A pairing packet can carry the pre-effect visibility flag. Any request in that
    # window must be denied before the server opens the body, and must not repeat.
    quiescent()
    hidden_pulls = {role: number(role, "pulls") for role in VIEWERS}
    for role, count in hidden_pulls.items():
        require(number(role, "down") == 0 and count <= 1
                and (count == 0 or get(role, "failedStatus") == "not_visible"),
                "A fully invisible tracked player received bytes or retried a pull")
    hidden_until = {role: number(role, "clock") + 45 for role in VIEWERS}
    await_state("invisible peers remain stable beyond the previous render grace period", lambda: all(
        number(role, "clock") >= hidden_until[role] for role in VIEWERS))
    require(all(number(role, "pulls") == hidden_pulls[role] and number(role, "down") == 0 for role in VIEWERS),
            "A settled invisible tracked player started a new cold pull")
    server("away")
    server("reveal")
    await_state("tracked publisher is visible but behind both cameras", lambda: all(
        custom(role) and get(role, "publisherInvisible") == "false" for role in VIEWERS))
    quiescent()
    require(all(number(role, "pulls") == hidden_pulls[role] and number(role, "down") == 0 for role in VIEWERS),
            "A tracked player behind both cameras started a cold pull")
    note("Tracked publisher sent zero body bytes while invisible or behind both cameras. "
         f"Server rejected {sum(hidden_pulls.values())} initial requests during entity pairing; "
         "the settled observers sent no further requests before approaching.")

    cold_started = time.monotonic()
    server("near cold")
    await_state("cold models assembled and rendered for both viewers", lambda: all(map(displayed, VIEWERS)))
    cold_elapsed = time.monotonic() - cold_started
    for role in VIEWERS:
        require(number(role, "down") == size and number(role, "pulls") == hidden_pulls[role] + 1,
                f"{role} did not fetch exactly one cold runtime body")
    cache_files = list((work / "ViewerA").rglob("elc-*.bin"))
    require(len(cache_files) == 1 and cache_files[0].stat().st_size > size,
            "Expected one committed disk cache file for ViewerA")
    with cache_files[0].open("rb") as cache_file:
        magic, declared_size = struct.unpack(">4sI", cache_file.read(8))
    require(magic == b"ELC\x01" and declared_size == size, "Viewer cache does not contain the expected encrypted record")
    earliest_finish = min(number(role, "lastBody") for role in VIEWERS)
    latest_start = max(number(role, "firstBody") for role in VIEWERS)
    overlap = max(0, earliest_finish - latest_start)
    note(f"Both viewers assembled the cold model in {cold_elapsed:.2f}s from approach ({size} bytes each, "
         f"{overlap} ms of overlapping body receipt). ViewerA committed a ciphertext record.")

    server("io-stats cold")
    delivery = dict(line.split("=", 1) for line in (signals / "server-io-stats").read_text().splitlines())
    logical_windows = 2 * math.ceil(size / (8 * 24 * 1024))
    require(int(delivery["directValidations"]) == 1 and int(delivery["stagedValidations"]) == 0
            and int(delivery["bufferedUploadBytes"]) == 0 and int(delivery["peakBufferedUploadBytes"]) == size,
            f"Unexpected upload validation or staging reservation: {delivery}")
    note(f"The dedicated server validated {size} received bytes directly and released the upload reservation. "
         "The unvalidated body never had to be staged and reread.")
    physical_windows = int(delivery["physicalWindows"])
    reused_windows = int(delivery["reusedWindows"]) + int(delivery["coalescedWindows"])
    read_bytes = int(delivery["readBytes"])
    require(0 < physical_windows < logical_windows and reused_windows > 0 and size <= read_bytes < 2 * size,
            f"Identical download windows were not shared: {delivery}")
    note(f"The dedicated server opened {physical_windows} physical windows for {logical_windows} viewer windows, "
         f"reading {read_bytes} bytes for {2 * size} bytes delivered.")

    warm_started = time.monotonic()
    restart("ViewerA")
    server("near warm")
    await_state("warm viewer rendering with current publication", lambda: displayed("ViewerA"))
    require(number("ViewerA", "pulls") == number("ViewerA", "down") == 0,
            "A warm process reused the view but sent a pull or downloaded body bytes")
    note(f"A new ViewerA process rebuilt the current view from disk in {time.monotonic() - warm_started:.2f}s including startup, with zero pulls and zero body bytes.")

    # ViewerB publishes the same generated model. ViewerA already caches that content from the Publisher.
    client("ViewerB", "public")
    await_state("ViewerB's public default", lambda: get("ViewerB", "viewerBKind") == "DEFAULT")
    client("ViewerB", "select duplicate")
    await_state("second same-hash publication", lambda: custom("ViewerB", "viewerB") and custom("ViewerA", "viewerB"))
    require(get("ViewerB", "viewerBSha") == digest, "Independently packed identical fixture content changed hash")
    await_state("same-hash duplicate staging file retires", lambda: len(body_files(size, digest)) == 1)
    blob, = body_files(size, digest)
    note(f"Two players published the same SHA-256 and shared one server body file ({digest}).")

    if args.player_cache:
        directory = work / "ViewerA/config/openysm_showcase_client/cache/showcase-client"
        index = directory / "player-cache.index"

        def owner_index():
            if not index.is_file():
                return ()
            data = index.read_bytes()
            return struct.unpack_from(">III", data) if len(data) >= 12 else ()

        # Both owners reference the same decoded body, even though ViewerB never sent it a second time.
        server("cache-positions shared")
        await_state("both players own the single encrypted body on the viewer", lambda:
                    get("ViewerA", "viewerBAssembly") == "true" and len(owner_index()) == 3
                    and owner_index()[1] == 2)
        old, = directory.glob("elc-*.bin")
        require(number("ViewerA", "down") == 0, "The restarted observer downloaded a shared body")
        server("away before-switch")
        client(PUBLISHER, "select-shared second-model")
        await_state("the server confirms the first player's new model", lambda:
                    custom(PUBLISHER) and get(PUBLISHER, "publisherSha") != digest
                    and get("ViewerA", "publisherSha") == get(PUBLISHER, "publisherSha"))
        new_digest = get(PUBLISHER, "publisherSha")
        quiescent()
        require(old.is_file() and number("ViewerA", "down") == 0, "A model announcement retired the old cache")
        server("cache-positions replacement")
        await_state("first new model loads while the second player still owns the old one", lambda:
                    displayed("ViewerA") and len(list(directory.glob("elc-*.bin"))) == 2)
        quiescent()
        require(old.is_file() and get("ViewerA", "viewerBSha") == digest, "A still-shared body was retired")
        restart("ViewerA", suffix="-cache-owner-restarted")
        await_state("the restarted observer reuses both entitled models", lambda:
                    displayed("ViewerA") and get("ViewerA", "viewerBAssembly") == "true")
        require(number("ViewerA", "down") == 0 and old.is_file(), "Restart lost a player's cache ownership")
        client("ViewerB", "select-shared second-model")
        await_state("the second player's replacement uses the already cached body", lambda:
                    get("ViewerA", "viewerBSha") == new_digest and get("ViewerA", "viewerBAssembly") == "true"
                    and not old.exists())
        require(number("ViewerA", "down") == 0 and len(list(directory.glob("elc-*.bin"))) == 1,
                "An existing shared replacement was pulled again or its old body survived")
        note("The committed old cache survived a model announcement, sharing, and restart. The final owner changed models, their verified replacement hit the cache, and the old encrypted file was removed without a network pull.")
        return

    client("ViewerA", f"pull {CANCEL_PULL_ID} {revision}")
    await_state("first window of a cancellable real transfer", lambda: number("ViewerA", "cancelParts") == 8)
    client("ViewerA", "cancel")
    await_state("server acknowledges cancelling the in-flight transfer", lambda: number("ViewerA", "failedId") == CANCEL_PULL_ID
                and get("ViewerA", "failedStatus") == "cancelled")
    client("ViewerA", f"ack {8 * 24 * 1024}")
    quiescent()
    require(number("ViewerA", "cancelParts") == 8, "Late acknowledgement reactivated a cancelled transfer")
    note("In-flight transfer stopped after eight parts. Late acknowledgement produced no additional part.")

    server("op again")
    await_state("ViewerB is promoted again", lambda: get("ViewerB", "operator") == "true")
    client("ViewerB", "abandon-page")
    await_state("abandoned management request receives a wire reply", lambda: number("ViewerB", "managerProbeId") > 0
                and number("ViewerB", "managerWireId") == number("ViewerB", "managerProbeId"))
    quiescent()
    require(number("ViewerB", "managerAcceptedId") == 0, "Abandoned page response replaced the client result")
    abandoned = number("ViewerB", "managerProbeId")
    client("ViewerB", "clamped-page")
    await_state("current management request accepts the clamped page", lambda: number("ViewerB", "managerAcceptedId") > abandoned
                and number("ViewerB", "managerAcceptedId") == number("ViewerB", "managerProbeId")
                and get("ViewerB", "managerAcceptedPage") == "0")
    note("The operator client ignored an abandoned reply and accepted the matching request with its corrected page number.")
    client("ViewerB", f"revoke {max(0, saved_revision - 1)} operator")
    quiescent()
    require(custom(PUBLISHER) and number(PUBLISHER, "publisherRevision") == revision,
            "An operator's stale revision removed the current publication")
    client("ViewerB", f"revoke {saved_revision} operator")
    await_state("operator revocation and viewer release", lambda: get(PUBLISHER, "publisherKind") == "DEFAULT"
                and get("ViewerA", "publisherKind") == "DEFAULT" and get("ViewerA", "publisherAssembly") == "false")
    require(custom("ViewerB", "viewerB") and blob.is_file(), "Revocation destroyed another player's same-hash reference")
    client("ViewerA", f"pull 1000003 {revision}")
    await_state("revoked revision cannot be pulled", lambda: number("ViewerA", "failedId") == 1_000_003)
    require(get("ViewerA", "publisherAssembly") == "false", "The old cached appearance was resurrected")
    note("OP revoked the targeted revision, observers released it, and the unchanged same-hash publisher retained the body file.")

    other_revision = number("ViewerB", "viewerBRevision")
    previous_bytes = number("ViewerA", "down")
    server("far")
    await_state("ViewerA leaves tracking", lambda: get("ViewerA", "dimension") == "minecraft:the_nether"
                and get("ViewerA", "viewerBKind") == "NONE")
    client("ViewerA", f"pullB 1000004 {other_revision}")
    await_state("server rejects a valid revision across dimensions", lambda: number("ViewerA", "failedId") == 1_000_004)
    require(get("ViewerA", "failedStatus") == "not_tracking" and number("ViewerA", "down") == previous_bytes,
            "Untracked player received model body or unexpected terminal status")
    note("A normal viewer's explicit request for a valid publication across dimensions was denied with zero body bytes.")

    server("near withdrawal")
    await_state("normal viewer tracks the surviving publisher", lambda: custom("ViewerA", "viewerB"))
    up_before_local = number("ViewerB", "up")
    client("ViewerB", "rapid-local")
    await_state("the final local mode withdraws the active public appearance", lambda: get("ViewerB", "clientMode") == "LOCAL"
                and get("ViewerA", "viewerBMode") == "LOCAL" and not blob.exists())
    quiescent()
    require(get("ViewerA", "viewerBMode") == "LOCAL" and not body_files(size, digest)
            and number("ViewerB", "up") == up_before_local, "An earlier selection survived the final LOCAL transition")
    note("Two rapid public selections followed by LOCAL withdrew the live reference with zero additional upload bytes.")
    client("ViewerB", "public again")
    await_state("returning publisher's default", lambda: get("ViewerB", "viewerBKind") == "DEFAULT")
    client("ViewerB", "select again")
    await_state("returning publisher's new custom reference", lambda: custom("ViewerB", "viewerB"))

    require(len(body_files(size, digest)) == 1, "Expected one new file before the shutdown test")
    client("ViewerB", "local final-withdrawal")
    await_state("final voluntary withdrawal releases the replacement body", lambda: not body_files(size, digest))


def run_old_peer_scenario(args, work, signals, watch, marker, wait_for):
    def await_state(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def report(name):
        path = signals / name
        return dict(line.split("=", 1) for line in path.read_text().splitlines()) if path.is_file() else {}

    def apply(signal, acknowledgement, action):
        marker(signals, signal, action)
        path = signals / acknowledgement
        await_state(f"{signal} {action}", lambda: path.is_file() and path.read_text() == action)

    def send(role, action):
        apply(f"action-{role}", f"applied-{role}", action)

    def operate(action):
        apply("server-action", "server-applied", action)

    def assert_old_peer_isolated():
        old = report("old-ViewerA")
        require(old.get("tracked") == "true" and old.get("negotiated") == "false"
                and old.get("publication") == "false" and old.get("remoteAssembly") == "false"
                and old.get("listed") == "false" and old.get("modelPayloads") == "0"
                and old.get("renderModel") not in ("showcase-directory", "local/showcase-fixture"),
                f"Historical client received standalone model state or wire payloads: {old}")

    await_state("both standalone peers and historical peer ready", lambda: all(
        report(name).get("ready") == "1" for name in ("state-Publisher", "state-ViewerB", "old-ViewerA")))
    operate("commands")
    operate("stage")
    send("Publisher", "public")
    await_state("standalone publisher's public default", lambda: report("state-Publisher").get("publisherKind") == "DEFAULT")
    send("Publisher", "select public")
    await_state("standalone publisher's custom model", lambda: report("state-Publisher").get("publisherKind") == "CUSTOM")
    operate("near")
    await_state("standalone observer renders publication beside historical observer", lambda:
                report("state-ViewerB").get("publisherRendered") == "true"
                and int(report("state-ViewerB").get("down", "0")) > 0
                and report("old-ViewerA").get("tracked") == "true")
    assert_old_peer_isolated()
    operate("directory")
    await_state("standalone observer renders the forced directory model", lambda:
                report("state-ViewerB").get("publisherKind") == "FORCED_DIRECTORY"
                and report("state-ViewerB").get("publisherBoundModel") == "showcase-directory"
                and report("state-ViewerB").get("publisherModelReady") == "true")
    deadline = time.monotonic() + 1
    await_state("historical peer wire observation interval", lambda: time.monotonic() >= deadline)
    assert_old_peer_isolated()
    require(report("state-ViewerB").get("oldDataModel") == "false", "Client indexed synthetic historical model")
    message = ("Historical .2 client joined and tracked the publisher with zero model payloads and no model "
               "negotiation or publication. The standalone observer rendered the publication and the forced directory "
               "model. The standalone server exposes only its own command and ignores the old model directory.")
    (work / "scenario.txt").write_text(message + "\n", encoding="utf-8")
    print(message, flush=True)


def run_actions_scenario(args, work, signals, watch, restart, marker, wait_for, action_id, available_port):
    def await_state(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def state(role):
        path = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in path.read_text().splitlines()) if path.is_file() else {}

    def send(role, action):
        marker(signals, f"action-{role}", action)
        path = signals / f"applied-{role}"
        await_state(f"{role} {action}", lambda: path.is_file() and path.read_text() == action)

    def server(action):
        marker(signals, "server-action", action)
        path = signals / "server-applied"
        await_state(f"server {action}", lambda: path.is_file() and path.read_text() == action)

    def near():
        return all(state(role).get("inLevel") == "true" and state(role).get("publisherRendered") == "true"
                   for role in VIEWERS)

    def action_announced(name):
        report = state(PUBLISHER)
        return (report.get("publisherAction") == name
                and int(report.get("publisherActionEnd", "0")) > int(report.get("publisherActionStart", "0")))

    def seek(role):
        return int(state(role).get("actionSeek", "-1"))

    def note(message):
        with (work / "scenario.txt").open("a", encoding="utf-8") as evidence:
            evidence.write(message + "\n")
        print(message, flush=True)

    viewer = "ViewerA"
    config_path = work / viewer / "config/openysm_showcase_client-client.toml"

    def client_config():
        return tomllib.loads(config_path.read_text(encoding="utf-8"))

    def verify_lod_config(config, master):
        expected = {"LodOptimization": master, "LodStrength": "HIGH",
                    "LodCrowdTrigger": True, "LodCrowdCount": 11, "LodDistanceTrigger": False,
                    "LodDistanceBlocks": 27, "LodFpsTrigger": True, "LodMinFps": 45}
        require("LodGeometry" not in config["general"] and all(config["general"].get(key) == value for key, value in expected.items()),
                f"LOD master, strength or thresholds did not persist: {config['general']}")

    def verify_settings_controls():
        require(client_config()["general"]["EnableFirstPersonAppearance"] is False, "Fresh client first-person appearance was enabled")
        send(viewer, "settings-disclaimer")
        require(client_config()["general"]["DisclaimerShow"] is False, "Disclaimer acknowledgement did not write immediately")
        original_config = config_path.read_bytes()
        send(viewer, "settings-edit invalid")
        require(config_path.read_bytes() == original_config, "Invalid performance drafts rewrote the client TOML")
        send(viewer, "settings-edit apply")
        applied = client_config()
        require(applied["general"]["EnableFirstPersonAppearance"] is True
                and applied["general"]["DisableSelfHands"] is True
                and applied["extra_player_render"]["DisablePlayerRenderThirdPerson"] is True
                and applied["loading_state_screen"]["LoadingStatePosition"] == "BOTTOM_RIGHT",
                "Apply did not persist settings across groups")
        require((applied["general"]["ShowcaseModelMemoryMB"], applied["general"]["ShowcaseCacheExpiryDays"]) == (64, 0),
                "Apply did not persist both performance settings")
        verify_lod_config(applied, True)
        send(viewer, "settings-edit save")
        saved_config = client_config()
        verify_lod_config(saved_config, False)
        require(saved_config["general"]["SoundVolume"] == 63, "Save did not persist the configure-only edit")
        require((saved_config["general"]["ShowcaseModelMemoryMB"], saved_config["general"]["ShowcaseCacheExpiryDays"]) == (64, 7),
                "Save did not persist the revised cache expiry")
        send(viewer, "settings-edit cancel")
        require(client_config() == saved_config, "An undone or cancelled settings draft reached disk")
        send(viewer, "settings-read saved")
        note("First-person appearance defaulted off. Its checkbox and Apply wrote the client TOML. Undo and Cancel discarded drafts.")
        note("The performance fields accepted keyboard input at 320x200, rejected invalid drafts, applied 64 MB and no time expiry, and reopened with the saved 64 MB and 7 days.")
        note("Desktop defaulted to off, Extreme, 8 models, 8 blocks, 48 FPS. All five choices accepted clicks. The TOML reloaded High, 11 models, 27 blocks, 45 FPS.")

    await_state("three upgraded clients ready", lambda: all(state(role).get("ready") == "1" for role in (PUBLISHER, *VIEWERS)))
    if args.settings_only:
        server("stage settings-only")
        verify_settings_controls()
        restart(viewer, suffix="-settings-restarted")
        await_state("restarted settings client negotiates policy", lambda: state(viewer).get("ready") == "1")
        send(viewer, "settings-read restarted")
        require((client_config()["general"]["ShowcaseModelMemoryMB"],
                 client_config()["general"]["ShowcaseCacheExpiryDays"]) == (64, 7),
                "Performance settings did not survive a fresh client JVM")
        verify_lod_config(client_config(), False)
        note("A fresh client JVM read the saved model budget, cache expiry, and collapsed LOD settings through the game panel.")
        return
    assert_legacy_config_hashes(work, signals)
    require_legacy_configs_unchanged(work)
    server("stage")
    server("near vanilla")
    send(PUBLISHER, "vanilla")
    await_state("local effective Vanilla mode and observer Vanilla reference", lambda: state(PUBLISHER).get("selfVanilla") == "true"
                and all(state(role).get("publisherKind") == "VANILLA" and state(role).get("publisherMode") == "VANILLA"
                        for role in VIEWERS))
    require(state(PUBLISHER).get("up") == "0" and all(state(role).get("down") == "0" for role in VIEWERS),
            "Vanilla mode transferred a model body")
    note("Vanilla mode became effective on the publisher, was observed by both clients, and transferred zero model bytes.")

    server("stage late")
    await_state("both observers outside the publisher dimension", lambda: all(state(role).get("dimension") == "minecraft:the_nether"
                    and state(role).get("inLevel") == "false" for role in VIEWERS))
    for role in VIEWERS:
        send(role, "model-menu permissions")
    await_state("both non-OP viewers have an initialized YSM home", lambda: all(
        state(role).get("modelMenu") in ("without-auth", "with-auth") for role in VIEWERS))
    require(all(state(role).get("operator") == "false" and state(role).get("adminEntry") == "false" for role in VIEWERS),
            "A non-OP viewer saw an actionable server management entry on YSM home")
    server("op")
    await_state("online promotion exposes the YSM home entry only for ViewerB", lambda:
                state("ViewerB").get("operator") == "true" and state("ViewerB").get("adminEntry") == "true"
                and state("ViewerA").get("adminEntry") == "false")
    send("ViewerB", "admin-open")
    await_state("direct management screen opened from the narrow home and accepted a page", lambda:
                state("ViewerB").get("adminScreen") == "true" and state("ViewerB").get("managerStatus") == "ok"
                and int(state("ViewerB").get("managerAcceptedId", "0")) > 0)
    send("ViewerB", "admin-close")
    await_state("management returns to the same YSM home", lambda: state("ViewerB").get("sameAdminHome") == "true"
                and state("ViewerB").get("adminEntry") == "true")
    server("deop")
    await_state("online demotion hides the entry on the same home and connection", lambda:
                state("ViewerB").get("operator") == "false" and state("ViewerB").get("adminEntry") == "false"
                and state("ViewerB").get("sameAdminHome") == "true" and state("ViewerB").get("connections") == "1")
    for role in VIEWERS:
        send(role, "menu-close permissions")
    note("ViewerA never had a management entry. Online OP promotion exposed ViewerB's entry and a click at 240×160 opened the live management screen. Online demotion hid it on the same home and connection.")
    send(PUBLISHER, "public")
    await_state("publisher default", lambda: state(PUBLISHER).get("publisherKind") == "DEFAULT")
    send(PUBLISHER, "select animated")
    await_state("validated animated fixture and local animation readiness",
                lambda: state(PUBLISHER).get("publisherKind") == "CUSTOM"
                and state(PUBLISHER).get("publisherTexture") == "§aSurface"
                and state(PUBLISHER).get("actionReady") == "true"
                and state(PUBLISHER).get("publisherBoundModel") == "\x00local:" + action_id
                and state(PUBLISHER).get("publisherModelReady") == "true")
    note("The public appearance retained the texture key with a Minecraft formatting marker.")
    send(PUBLISHER, "play extra0")
    await_state("bounded long action announced", lambda: action_announced("extra0"))
    await_state("the owner starts playing the action before either observer joins", lambda:
                int(state(PUBLISHER).get("clock", "0")) >= int(state(PUBLISHER)["publisherActionStart"]) + 12
                and state(PUBLISHER).get("publisherSwitching") == "true")
    server("near late")
    await_state("late observers consume elapsed animation offsets", lambda: near() and all(seek(role) > 0 for role in VIEWERS))
    note(f"The real render predicates sought an already-running action {seek('ViewerA')} and {seek('ViewerB')} ticks after start.")

    action_roles = (PUBLISHER, *VIEWERS)
    await_state("the long action is playing on the owner and both observers", lambda: all(
        state(role).get("publisherAction") == "extra0" and state(role).get("publisherSwitching") == "true"
        and state(role).get("publisherSelectedAction") == "extra0" for role in action_roles))
    original_end = int(state(PUBLISHER)["publisherActionEnd"])
    send(PUBLISHER, "walk")
    await_state("stock client consumes the forward key and stops its own action", lambda:
                state(PUBLISHER).get("forwardConsumed") == "true" and state(PUBLISHER).get("publisherSwitching") == "false")
    stop_deadline = time.monotonic() + 5
    await_state("look action stops on all clients before expiration", lambda: time.monotonic() >= stop_deadline or all(
        state(role).get("publisherAction") == "" and state(role).get("publisherSwitching") == "false"
        for role in action_roles))
    stopped = {role: state(role) for role in action_roles}
    require(all(report.get("publisherAction") == "" and report.get("publisherSwitching") == "false"
                for report in stopped.values()), "Movement stopped the owner's animation, but action remained on: "
                + ", ".join(f"{role}={report.get('publisherAction')!r}/{report.get('publisherSwitching')}"
                            for role, report in stopped.items()))
    remaining = min(original_end - int(report["clock"]) for report in stopped.values())
    require(remaining >= 60 and near(), "Action stop was not observed on the rendered model well before expiry")
    note(f"Forward input stopped the owner's emote and both observers cleared it with {remaining} ticks left before natural expiry.")

    server("stage expired")
    await_state("both observers detached before the short action", lambda: all(state(role).get("dimension") == "minecraft:the_nether"
                    and state(role).get("publisherKind") == "NONE" for role in VIEWERS))
    send(PUBLISHER, "play extra1")
    await_state("bounded short action announced", lambda: action_announced("extra1"))
    end = int(state(PUBLISHER)["publisherActionEnd"])
    await_state("the short action ends before the observers return", lambda: int(state(PUBLISHER).get("clock", "0")) >= end + 5)
    server("near expired")
    await_state("the model renders again after the short action deadline", near)
    settle_until = time.monotonic() + 1
    await_state("check rendered clients after animation deadline", lambda: time.monotonic() >= settle_until)
    require(all(state(role).get("expiredSeeks") == "0" for role in VIEWERS), "A late client played an already-expired action")
    note("Both late observers rendered the model after a second action's expiration without seeking that expired action.")

    def executed_parity(role):
        report = state(role)
        timeline = float(report.get("parityTimeline", "nan"))
        return (report.get("publisherRendered") == "true" and report.get("parityEntry") == "29.0"
                and report.get("parityExit") == "31.0" and report.get("parityRunning") == "37.0"
                and 22 <= timeline <= 23 and int(report.get("paritySounds", "0")) > 0
                and report.get("parityVehicle") == "true" and report.get("parityProjectile") == "true"
                and report.get("parityWidth") == "0.625" and report.get("parityHeight") == "0.75")

    await_state("observer controller state, function/timeline result, queued sound, attachments and model scales", lambda:
                all(executed_parity(role) for role in VIEWERS))
    note("Both observers executed the controller's on-entry, transition and on-exit callbacks, ran the timeline's "
         "model function with a loop and random math, queued a custom model sound, and assembled both attachment "
         "types and model scales from the publication.")

    if args.action_source:
        await_state("the next independent MXC timeline unit ran after a bare return", lambda:
                    all(state(role).get("parityNextUnit") == "43.0" for role in VIEWERS))
        note("Early return skipped the rest of its MXC timeline unit, and a separate unit still ran on both observers.")

    await_state("observers accepted a particle spawned by the timeline script", lambda:
                all(state(role).get("parityParticle") == "true" for role in VIEWERS))
    note("The published timeline's ysm.particle call succeeded on both observers.")

    def check_math(roles, choice, mode):
        expected = (0.84375 if choice else 0.15625, 0.5, 3, 6, math.pi / 2)
        for role in roles:
            values = tuple(map(float, state(role)["parityMath"].split(",")))
            note(f"{mode} {role} outfit={choice} curve/alias/fixed/dice/angle={values}")
            require(all(abs(a - b) < 0.0001 for a, b in zip(values, expected, strict=True)),
                    f"{role} MoLang bone scales differ from {expected}")

    if not args.action_source:
        await_state("the authored init makes the outfit visible before a state update", lambda: all(
            state(role).get("parityOutfit") == "1.0" for role in VIEWERS))
    send(PUBLISHER, "sync-model-event")
    await_state("observers execute their model's @sync handler with the relayed argument", lambda:
                all(state(role).get("paritySync") == "41.0" for role in VIEWERS))
    note("The publisher's imported function called ysm.sync and both observers evaluated their @sync script with 41.")

    if not args.action_source:
        await_state("unassigned roaming outfit uses the model default on both observers", lambda: all(
            state(role).get("parityOutfit") == "1.0" for role in VIEWERS))
        await_state("the unselected child is inactive but an unrelated dotted dynamic controller plays", lambda: all(
            state(role).get("parityChildScale") == "1.0" and state(role).get("parityDottedRootScale") == "3.0"
            and state(role).get("parityGrandchildScale") == "1.0"
            and state(role).get("parityParallelChildScale") == "1.0" for role in action_roles))
        check_math(action_roles, 1, "PUBLIC default")
        note("Both public observers rendered the authored default for an unassigned roaming outfit.")
    send(PUBLISHER, "authored-radio cobalt off")
    await_state("live authored radio form and scoped string reach both observers with persistence OFF", lambda: all(
        state(role).get("persistActions") == "false" and state(role).get("publisherForm") == "1.0"
        and state(role).get("parityRadio") == "cobalt" for role in VIEWERS))
    note("With persistence OFF both observers received the authored radio form and evaluated its cobalt assignment.")
    server("op enable-persistence")
    send("ViewerB", "model-menu enable-persistence")
    await_state("the management entry is available for the persistence toggle", lambda:
                state("ViewerB").get("adminEntry") == "true")
    send("ViewerB", "admin-open enable-persistence")
    send("ViewerB", "admin-cap persistence")
    send("ViewerB", "limits-persist")
    send("ViewerB", "limits-save persistence")
    await_state("operator enables animation persistence for the recovery test", lambda: all(
        state(role).get("persistActions") == "true" for role in action_roles))
    send("ViewerB", "limits-back persistence")
    send("ViewerB", "admin-close persistence")
    send("ViewerB", "menu-close persistence")
    server("deop enable-persistence")
    if not args.action_source:
        for choice in (0, 1):
            send(PUBLISHER, f"authored-outfit {choice}")
            await_state(f"outfit checkbox applies {choice} on the editor and both public observers", lambda: all(
                state(role).get("parityOutfit") == f"{choice}.0" for role in action_roles))
            clip = "hold_mainhand$minecraft:stick" if choice == 1 else "(ambiguous)"
            await_state(f"held clip selector at outfit choice {choice}", lambda: all(
                state(role).get("parityHold") == clip for role in action_roles))
            await_state(f"referenced child follows only the parent state at outfit choice {choice}", lambda: all(
                state(role).get("parityChildScale") == ("2.0" if choice == 0 else "1.0")
                and state(role).get("parityDottedRootScale") == "3.0"
                and state(role).get("parityGrandchildScale") == ("4.0" if choice == 0 else "1.0")
                and state(role).get("parityParallelChildScale") == ("5.0" if choice == 0 else "1.0") for role in action_roles))
            check_math(action_roles, choice, "PUBLIC")
        note("The outfit checkbox propagated zero and one, and the hold selector distinguished one active clip from two, on all clients.")
    send(PUBLISHER, "authored-radio ochre on")
    await_state("the ON radio edit changes both observers to ochre", lambda: all(
        state(role).get("parityRadio") == "ochre" for role in VIEWERS))
    send(PUBLISHER, "authored-radio cobalt on")
    await_state("the ON radio edit changes both observers to cobalt", lambda: all(
        state(role).get("parityRadio") == "cobalt" for role in VIEWERS))

    if not args.action_source:
        send(PUBLISHER, "motion-camera hold")
        send(PUBLISHER, "play extra3 hold")
        await_state("all real player controllers hold the finished transform", lambda: all(
            state(role).get("publisherActionHold") == "true" and state(role).get("publisherHoldComplete") == "true"
            and state(role).get("publisherSelectedAction") == "extra3" for role in action_roles))
        restart(PUBLISHER, suffix="-motion-state")
        await_state("publisher restored the approved body and held-state snapshot without upload", lambda:
            state(PUBLISHER).get("publisherActionResumed") == "true" and state(PUBLISHER).get("up") == "0")
        send(PUBLISHER, "motion-camera restored-hold")
        server("stage restored-hold")
        server("near restored-hold")
        await_state("publisher and observers resume the terminal transform and durable palette", lambda: all(
            state(role).get("publisherActionResumed") == "true" and state(role).get("publisherHoldComplete") == "true"
            and state(role).get("publisherSelectedAction") == "extra3"
            and state(role).get("publisherSavedRadio") == "cobalt" for role in action_roles))
        send(PUBLISHER, "play-stop held-player")
        await_state("explicit stop clears held state for all players", lambda: all(
            state(role).get("publisherAction") == "" for role in action_roles))
        note("Publisher and both observers restored the same held player action and authored palette after a client JVM restart, without uploading again.")


    def attachments_are(cart, arrow):
        return all((report.get("cartState"), report.get("arrowState")) == (cart, arrow)
                   for report in (state(role) for role in VIEWERS))

    server("attachments")
    await_state("both observers bind the published model to stock minecart and arrow entities", lambda:
                attachments_are("remote", "remote"))
    if not args.action_source:
        def attachment_scales(choice):
            return all(state(role).get("cartPrivateScale") == "2.0" and state(role).get("arrowPrivateScale") == "3.0"
                       and state(role).get("cartSnapshotScale") == f"{choice}.0"
                       and state(role).get("arrowSnapshotScale") == f"{choice}.0"
                       and state(role).get("arrowOwnerLocalScale") == "0.5"
                       and state(role).get("arrowLatchedScale") == "0.5" for role in VIEWERS)
        await_state("public cart and arrow seed distinct local values", lambda: attachment_scales(1))
        for choice in (0, 1):
            send(PUBLISHER, f"authored-outfit {choice} attachments")
            await_state(f"attachment pose shows owner value {choice} without overwriting attachment-local state",
                        lambda: attachments_are("remote", "remote") and attachment_scales(choice))
        note("Both observers kept distinct one-shot cart and arrow variables through owner snapshot updates 1 → 0 → 1.")
    server("dismount")
    await_state("dismounted minecart returns to vanilla while the arrow retains the model", lambda:
                attachments_are("vanilla", "remote"))
    server("ownerless")
    await_state("already-tracked arrow returns to vanilla without an owner", lambda:
                attachments_are("vanilla", "vanilla"))
    server("restore-owner")
    await_state("already-tracked arrow binds when the publisher becomes its owner", lambda:
                attachments_are("vanilla", "remote"))
    server("swap-owner")
    await_state("the new arrow owner alone binds their local appearance", lambda:
                state("ViewerA").get("arrowState") == "vanilla" and state("ViewerB").get("arrowState") == "local"
                and all(state(role).get("cartState") == "vanilla" for role in VIEWERS))
    server("restore-owner before withdrawal")
    await_state("already-tracked arrow binds once more for the publisher", lambda:
                attachments_are("vanilla", "remote"))
    send(PUBLISHER, "local withdraw attachments")
    await_state("publication withdrawal clears the arrow renderer", lambda: attachments_are("vanilla", "vanilla"))
    note("Both observers bound the public cart and arrow. The cart released on dismount. "
         "The arrow followed owner changes, used the new owner's LOCAL appearance only on that client, and released for observers on withdrawal.")

    send(PUBLISHER, "model-menu")
    await_state("the model menu initializes its model filter controls", lambda:
                state(PUBLISHER).get("modelMenu") in ("without-auth", "with-auth"))
    require(state(PUBLISHER).get("modelMenu") == "without-auth", "The model menu showed an empty authorization filter")
    await_state("both same-named source widgets are at the root of the actual picker", lambda:
                state(PUBLISHER).get("modelRootCards") == "2" and state(PUBLISHER).get("modelCollisionSafe") == "true"
                and state(PUBLISHER).get("syntheticLocalFolder") == "false")
    note("The model menu showed both same-named models at its root, with the local source distinguished from the server directory.")
    send(PUBLISHER, "pick-local prepare")
    send(PUBLISHER, "pick-local install")
    await_state("the local model card selects its exact source", lambda: state(PUBLISHER).get("selfAtLocalCard") == "true")
    if not args.action_source:
        send(PUBLISHER, "menu-close local-outfit")
        send(PUBLISHER, "motion-camera local-outfit")
        uploaded = state(PUBLISHER)["up"]
        await_state("the tracked arrow binds only to its LOCAL owner's fallback source", lambda:
                    state(PUBLISHER).get("arrowState") == "local" and attachments_are("vanilla", "vanilla"))
        await_state("the LOCAL arrow receives the owner's finite 2e6 value without sharing its private state", lambda:
                    state(PUBLISHER).get("arrowOwnerLocalScale") == "2.0"
                    and state(PUBLISHER).get("arrowLatchedScale") == "2.0"
                    and state(PUBLISHER).get("arrowPrivateScale") == "3.0")
        for choice in (0, 1):
            send(PUBLISHER, f"authored-outfit {choice}")
            await_state(f"the LOCAL owner and arrow apply outfit choice {choice} without resetting arrow initialization", lambda:
                        state(PUBLISHER).get("clientMode") == "LOCAL" and state(PUBLISHER).get("parityOutfit") == f"{choice}.0"
                        and state(PUBLISHER).get("arrowSnapshotScale") == f"{choice}.0"
                        and state(PUBLISHER).get("arrowPrivateScale") == "3.0"
                        and state(PUBLISHER).get("arrowOwnerLocalScale") == "2.0"
                        and state(PUBLISHER).get("arrowLatchedScale") == "2.0")
            await_state(f"the LOCAL child follows its parent at outfit choice {choice}", lambda:
                        state(PUBLISHER).get("parityChildScale") == ("2.0" if choice == 0 else "1.0")
                        and state(PUBLISHER).get("parityDottedRootScale") == "3.0"
                        and state(PUBLISHER).get("parityGrandchildScale") == ("4.0" if choice == 0 else "1.0")
                        and state(PUBLISHER).get("parityParallelChildScale") == ("5.0" if choice == 0 else "1.0"))
            check_math((PUBLISHER,), choice, "LOCAL")
            send(PUBLISHER, f"check-arm-visibility {choice}")
        note("LOCAL sleeve surfaces followed both outfit changes; independent arm scales, duplicates and namesakes stayed intact.")
        send(PUBLISHER, "authored-radio ochre")
        await_state("the private flat form is live before rebuilding controllers", lambda:
                    state(PUBLISHER).get("persistActions") == "true" and state(PUBLISHER).get("parityRadio") == "ochre")
        send(PUBLISHER, "rebuild-local-controllers")
        rebuilt = int(state(PUBLISHER)["localPlayerTick"])
        await_state("the same local model recovers its saved form after a controller reset", lambda:
                    int(state(PUBLISHER).get("localPlayerTick", 0)) >= rebuilt + 10
                    and state(PUBLISHER).get("parityRadio") == "ochre" and state(PUBLISHER).get("parityOutfit") == "1.0")
        note("LOCAL controller rebuild retained the private radio value and outfit on the same model.")
        send(PUBLISHER, "check-item-stages")
        note("Both hands matched only their own hold/use/swing continuation, not a different root, absent clip or foreign slot.")
        send(PUBLISHER, "check-author-avatars")
        note("LOCAL details registry after restart: absent, 32px, 256px for two same-name creators after a blank row.")
        require(state(PUBLISHER)["up"] == uploaded, "The LOCAL outfit change uploaded a body")
        note("The LOCAL arrow inherited 2e6, followed outfit zero and one, and retained its own initialization without uploading.")
        send(PUBLISHER, "model-menu local-outfit")
    send(PUBLISHER, "legacy-local-favorite")
    await_state("legacy local favorite resolves to the local card alone", lambda:
                state(PUBLISHER).get("favoriteLocalCard") == "true" and state(PUBLISHER).get("favoriteDirectoryCard") == "false")
    send(PUBLISHER, "toggle-favorite clear")
    await_state("the actual star button removes the old favorite", lambda: state(PUBLISHER).get("favoriteLocalCard") == "false")
    send(PUBLISHER, "toggle-favorite add")
    await_state("the actual star button saves only the local card", lambda:
                state(PUBLISHER).get("favoriteLocalCard") == "true" and state(PUBLISHER).get("favoriteDirectoryCard") == "false")
    before = int(state(PUBLISHER)["up"])
    send(PUBLISHER, "public choose directory")
    await_state("the public default is ready before choosing a server model", lambda: state(PUBLISHER).get("publisherKind") == "DEFAULT")
    # The first click on a deferred directory entry starts its loader. Retry the normal button once ready.
    send(PUBLISHER, "pick-directory prepare")
    await_state("the selected directory texture and model are ready in the picker", lambda:
                state(PUBLISHER).get("directoryCardReady") == "true")
    send(PUBLISHER, "pick-directory apply")
    await_state("the same-named server card publishes its directory reference", lambda:
                state(PUBLISHER).get("publisherKind") == "DIRECTORY" and state(PUBLISHER).get("publisherModel") == action_id)
    require(int(state(PUBLISHER)["up"]) == before, "Selecting a server directory card uploaded the local model")
    await_state("the observer binds the chosen directory model", lambda:
                state(viewer).get("publisherKind") == "DIRECTORY" and state(viewer).get("publisherBoundModel") == action_id)
    send(viewer, "verify-directory-roaming")
    note("An empty Showcase snapshot did not shadow the already-bound directory model's legacy roaming holder.")
    note("The two cards selected their own sources. The legacy favorite and the star button marked only the local card, and choosing the server card uploaded zero model bytes.")
    directory_texture = state(PUBLISHER)["publisherTexture"]
    restart(PUBLISHER, suffix="-directory-reconnect")
    await_state("the restored directory model loads for the owner without opening the picker", lambda:
                state(PUBLISHER).get("clientMode") == "PUBLIC" and state(PUBLISHER).get("publisherKind") == "DIRECTORY"
                and state(PUBLISHER).get("publisherTexture") == directory_texture
                and state(PUBLISHER).get("publisherBoundModel") == action_id
                and state(PUBLISHER).get("directoryCardReady") == "true")
    require(state(PUBLISHER)["offers"] == "0" and state(PUBLISHER)["up"] == "0",
            "Restoring the directory appearance uploaded a model from the client")
    note("The publisher restarted into the same public directory model and texture without opening the picker or uploading any model bytes.")

    require_legacy_configs_unchanged(work)

    verify_settings_controls()

    await_state("ViewerA sees its isolated local model source", lambda: state(viewer).get("settingsSource") == "true")
    send(viewer, "settings-select")
    await_state("ViewerA applies its own local model's default texture", lambda:
                state(viewer).get("settingsTexture") in ("surface", "accent"))
    default_texture = state(viewer)["settingsTexture"]
    texture = "accent" if default_texture == "surface" else "surface"
    send(viewer, f"settings-texture {texture}")
    await_state("ViewerA applied a nondefault texture", lambda: state(viewer).get("settingsTexture") == texture)

    send(viewer, "hud-edit cancel")
    send(viewer, "hud-edit save")
    hud_state = signals / f"hud-{viewer}"
    send(viewer, "hud-read saved")
    saved_hud = hud_state.read_text()
    require("shown=false" in saved_hud, "The fixture did not persist the HUD visibility change")

    def publication_sends():
        report = state(viewer)
        return tuple(int(report[key]) for key in ("publicSelects", "offers", "up"))

    def check_preferences(stage):
        send(viewer, f"settings-read {stage}")
        require(client_config()["general"]["EnableFirstPersonAppearance"] is True, f"First-person appearance setting lost {stage}")
        send(viewer, f"hud-read {stage}")
        require(hud_state.read_text() == saved_hud, f"ViewerA lost the HUD settings {stage}")

    observers = (PUBLISHER, "ViewerB")
    scope = state(viewer)["serverScope"]
    address = state(viewer)["serverAddress"]
    require(address == (signals / "server-ready").read_text(), "Missing configured quick-play server address")
    require(state(viewer)["clientMode"] == "LOCAL" and publication_sends() == (0, 0, 0),
            "Fresh ViewerA publicly advertised its local model")

    def local_on_observers():
        return all(report.get("viewerAMode") == "LOCAL" and report.get("viewerAKind") == "VANILLA"
                   and report.get("viewerARenderedTexture") == "" for report in map(state, observers))

    def check_local_look(stage, connection, expected_address, sent):
        await_state(f"ViewerA negotiates its new LOCAL session and binds the private model {stage}", lambda:
                    state(viewer).get("connections") == str(connection) and state(viewer).get("serverAddress") == expected_address
                    and state(viewer).get("settingsTexture") == texture and state(viewer).get("clientMode") == "LOCAL")
        require(state(viewer)["serverScope"] == scope, f"Fixture changed the world scope {stage}")
        server(f"settings-observe {stage}")
        await_state(f"both observers receive vanilla for ViewerA {stage}", local_on_observers)
        check_preferences(stage)
        require(publication_sends() == sent, f"ViewerA automatically sent a public selection or model body {stage}")

    def body_files():
        return set((work / "server").glob("**/openysm_showcase_server/saved-looks/*.look"))

    def view_matches(report, digest):
        return (report.get("viewerAKind") == "CUSTOM" and report.get("viewerAMode") == "PUBLIC"
                and report.get("viewerAModel") == "settings-fixture" and report.get("viewerATexture") == texture
                and report.get("viewerASha") == digest)

    def check_public_look(stage, connection, expected_offers, expected_bytes):
        await_state(f"ViewerA restores the server-confirmed custom appearance {stage}", lambda:
                    state(viewer).get("connections") == str(connection) and state(viewer).get("clientMode") == "PUBLIC"
                    and texture in (state(viewer).get("settingsTexture"), state(viewer).get("viewerARenderedTexture"))
                    and view_matches(state(viewer), original_digest))
        report = state(viewer)
        require(report["serverScope"] == scope and report["serverAddress"] == address,
                f"ViewerA did not rejoin the configured server {stage}")
        require((int(report["offers"]), int(report["up"])) == (expected_offers, expected_bytes),
                f"Unexpected new publication body {stage}")
        server(f"settings-observe {stage}")
        await_state(f"both observers bind the same model and nondefault texture {stage}", lambda:
                    all(view_matches(report, original_digest) and report.get("viewerARenderedTexture") == texture
                        for report in map(state, observers)))
        check_preferences(stage)

    def await_offline_look():
        require(any(hashlib.sha256(path.read_bytes()).hexdigest() == original_digest for path in body_files()),
                "Disconnect released the owner's confirmed runtime package")
        await_state("observers lose the disconnected ViewerA reference", lambda:
                    all(report.get("viewerAKind") == "NONE" for report in map(state, observers)))

    def rejoin(stage, target="", check_disconnected=None):
        joined = signals / f"joined-{viewer}"
        joined.unlink()
        action = f"settings-rejoin {stage}" + (f" {target}" if target else "")
        send(viewer, action)
        server(f"settings-disconnect {stage}")
        await_state("the server released the preceding ViewerA connection", lambda:
                    viewer not in (signals / "server-presence").read_text().split())
        if check_disconnected is not None:
            check_disconnected()
        marker(signals, f"settings-reconnect-{viewer}", action)
        await_state(f"ViewerA reaches PLAY in the same JVM {stage}", joined.is_file)

    send(viewer, "look-menu publish")
    send(viewer, "look-mode public")
    await_state("the Public confirmation leaves ViewerA in LOCAL", lambda:
                state(viewer).get("publicConfirm") == "true" and state(viewer).get("clientMode") == "LOCAL")
    require(publication_sends() == (0, 0, 0), "Public was activated before confirmation")
    send(viewer, "look-confirm")
    await_state("confirmed public entry starts at the server default", lambda:
                state(viewer).get("clientMode") == "PUBLIC" and state(viewer).get("viewerAKind") == "DEFAULT")
    require(publication_sends()[1:] == (0, 0), "Public entry leaked the private model before an explicit selection")
    send(viewer, "model-menu publish")
    await_state("the actual picker shows ViewerA's model card", lambda: state(viewer).get("settingsCards") == "1")
    send(viewer, "pick-settings publish")
    await_state("ViewerA's explicit model choice is acknowledged", lambda:
                state(viewer).get("viewerAKind") == "CUSTOM" and state(viewer).get("viewerAModel") == "settings-fixture"
                and state(viewer).get("viewerATexture") == default_texture)
    send(viewer, f"settings-texture {texture} public")
    send(viewer, "menu-close publish")
    await_state("ViewerA's nondefault public texture is acknowledged", lambda:
                state(viewer).get("viewerATexture") == texture and state(viewer).get("settingsTexture") == texture)
    original_digest = state(viewer)["viewerASha"]
    require(len(original_digest) == 64, "ViewerA's publication lacks a runtime package digest")
    check_public_look("on-explicit-publication", 1, 1, int(state(viewer)["viewerABytes"]))
    note("ViewerA confirmed Public in the YSM modes screen, picked its own model, and both observers bound the acknowledged nondefault texture.")

    sent = publication_sends()
    rejoin("public-same-jvm", check_disconnected=await_offline_look)
    check_public_look("after-same-jvm-rejoin", 2, sent[1], sent[2])
    restart(viewer, await_offline_look)
    check_public_look("after-public-jvm-restart", 1, 0, 0)
    note(f"ViewerA rejoined and later restarted its JVM. Both sessions recovered {original_digest} with texture {texture} and sent zero upload bytes.")

    alternate_port = available_port()
    server(f"settings-listen {alternate_port}")
    alternate_address = f"127.0.0.1:{alternate_port}"
    sent = publication_sends()
    rejoin("different-address", alternate_address, await_offline_look)
    check_local_look("at-a-different-address", 2, alternate_address, sent)
    rejoin("original-address", address)
    check_public_look("back-at-the-original-address", 3, sent[1], sent[2])
    note("The same world at a different configured address stayed LOCAL to ViewerA with zero automatic offers or uploaded bytes. The original address restored the publication.")

    def change_local_source():
        await_offline_look()
        geometry = work / viewer / "config/openysm_showcase_client/models/custom/settings-fixture/main.json"
        source = json.loads(geometry.read_text(encoding="utf-8"))
        source["minecraft:geometry"][0]["bones"][0]["cubes"][0]["size"][0] = 7
        geometry.write_text(json.dumps(source), encoding="utf-8")

    restart(viewer, change_local_source, suffix="-changed-source")
    check_public_look("with-a-changed-local-source", 1, 0, 0)
    await_state("ViewerA draws the approved runtime after its local source changes", lambda:
                state(viewer).get("viewerARenderedTexture") == texture and bool(body_files()))
    note("An edited source at the same path restored the approved runtime and nondefault texture with zero upload bytes.")

    send(viewer, "look-menu withdraw")
    send(viewer, "look-mode local")
    send(viewer, "menu-close withdraw")
    await_state("explicit LOCAL withdrawal leaves the private model and retires ViewerA's public body", lambda:
                state(viewer).get("clientMode") == "LOCAL" and state(viewer).get("settingsTexture") == texture
                and local_on_observers() and not body_files())
    sent = publication_sends()
    rejoin("local-same-jvm")
    check_local_look("after-local-rejoin", 2, address, sent)
    restart(viewer, suffix="-local-reconnect")
    check_local_look("after-local-jvm-restart", 1, address, (0, 0, 0))
    note("After explicit LOCAL withdrawal, a rejoin and a new JVM kept the private model and texture with zero automatic sends. Disclaimer, settings and HUD survived both JVM restarts.")


def run_local_model(args, work, signals, watch, marker, wait_for):
    def report(role):
        path = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in path.read_text().splitlines()) if path.is_file() else {}

    def await_state(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def apply(signal, acknowledgement, action):
        marker(signals, signal, action)
        path = signals / acknowledgement
        await_state(f"{signal} {action}", lambda: path.is_file() and path.read_text() == action)

    def client(role, action):
        apply(f"action-{role}", f"applied-{role}", action)

    def server(action):
        apply("server-action", "server-applied", action)

    def both_viewers(predicate):
        return all(predicate(report(role)) for role in VIEWERS)

    ready_key = "localSource" if args.staged_upload else "importedModelReady"
    await_state("model ready in isolated publisher", lambda: report(PUBLISHER).get(ready_key) == "true"
                and both_viewers(lambda state: state.get("ready") == "1"))
    server("stage")
    client(PUBLISHER, "public")
    await_state("publisher starts from public default", lambda: report(PUBLISHER).get("publisherKind") == "DEFAULT")
    if args.model_motion:
        server("near before-publication")
        await_state("both observers track the publisher before model binding", lambda: both_viewers(
            lambda report: report.get("inLevel") == "true" and "motionHealth" in report))
        server("motion-health 12")
        await_state("both observers already know the publisher's health", lambda: both_viewers(
            lambda report: report.get("motionHealth") == "12.0"))
    client(PUBLISHER, "select staged" if args.staged_upload else "select-imported")

    def uploaded_or_rejected():
        state = report(PUBLISHER)
        upload_status = state.get("uploadStatus", "")
        if state.get("clientStatus", "").startswith("pack_") or upload_status not in ("", "published"):
            raise RuntimeError(f"Model rejected: {upload_status or state['clientStatus']}")
        return state.get("publisherKind") == "CUSTOM"

    await_state("server validates model publication", uploaded_or_rejected)
    size = int(report(PUBLISHER)["publisherBytes"])
    server("io-stats uploaded")
    io = dict(line.split("=", 1) for line in (signals / "server-io-stats").read_text().splitlines())
    require(int(io["bufferedUploadBytes"]) == 0 and int(io["directValidations"]) + int(io["stagedValidations"]) == 1,
            f"Expected exactly one completed validation and released reservation: {io}")
    if args.staged_upload:
        require(size > 4 * 1024 * 1024 and io["stagedValidations"] == "1" and io["peakBufferedUploadBytes"] == "0",
                f"Large fixture used the wrong staging lane: {size} bytes, {io}")
    server("near")
    await_state("both observers assemble and bind imported runtime model", lambda: both_viewers(lambda state:
                state.get("publisherAssembly") == "true" and state.get("publisherRendered") == "true"
                and int(state.get("down", "0")) == size))
    if args.model_motion:
        client(PUBLISHER, "motion-camera")
        peers = (PUBLISHER, *VIEWERS)
        await_state("owner and observers have evaluated the installed model", lambda:
                    all("motionGraph" in report(role) for role in peers))
        def health_values():
            return tuple(float(report(role)["motionHealth"]) for role in peers)
        initial_health = health_values()
        initial_max = tuple(float(report(role)["motionMaxHealth"]) for role in peers)
        print(f"Health supplied to the imported model (owner, viewers): {initial_health}; maximum: {initial_max}.", flush=True)
        def play(slot):
            client(PUBLISHER, f"motion-play {slot}")
            action = report(PUBLISHER).get("motionRequested")
            require(bool(action), "The model's action slot did not resolve")
            await_state(f"the owner and two observers evaluate real asset action slot {slot}", lambda:
                        all(report(role).get("motionLastAction") == action for role in peers))
        if args.motion_walk is not None:
            pose_keys = ("publisherAction", "motionAction", "motionMain", "motionSwing", "motionOnGround",
                         "motionGroundSpeed", "motionForward", "motionStrafe")

            def poses():
                return {role: tuple(report(role).get(key) for key in pose_keys) for role in peers}

            def all_stopped():
                return all(report(role).get("publisherAction") == report(role).get("motionAction") == "" for role in peers)

            client(PUBLISHER, "motion-chat-key")
            chat_kept_lock = report(PUBLISHER).get("motionLocked") == "false"
            print(f"Chat left the animation lock off: {chat_kept_lock}.", flush=True)
            if not chat_kept_lock:
                client(PUBLISHER, "motion-toggle-lock restore")
                await_state("explicit unlock isolates the walking test", lambda:
                            report(PUBLISHER).get("motionLocked") == "false")
            server("motion-face-east")
            await_state("owner and both observers see the start of the east-facing walk", lambda:
                        all(abs(float(report(role).get("motionX", "100"))) < 0.05 for role in peers))
            start = float(report(PUBLISHER)["motionX"])
            play(args.motion_walk)
            action = report(PUBLISHER)["motionRequested"]
            require(report(PUBLISHER)["publisherActionEnd"] == "-1", "Choose a looping action for --motion-walk")
            print(f"Ready to walk with action active: {poses()}", flush=True)
            client(PUBLISHER, "walk 38")
            moving_samples = []
            for distance in (1, 3, 5):
                await_state(f"owner and both observers move at least {distance} blocks east", lambda:
                            all(float(report(role).get("motionX", str(start))) - start >= distance for role in peers))
                moving_samples.append(poses())
                print(f"Moving east by {distance} blocks: {moving_samples[-1]}", flush=True)
                require(all_stopped(), f"Movement did not interrupt the action: {poses()}")
            await_state("the owner stops pressing forward", lambda: float(report(PUBLISHER)["motionForward"]) == 0)
            send_again = f"motion-play {args.motion_walk} burst"
            client(PUBLISHER, send_again)
            await_state("the same looping action has restarted on all peers", lambda:
                        all(report(role).get("motionAction") == action for role in peers))
            client(PUBLISHER, "motion-stop-burst")
            deadline = time.monotonic() + 2
            await_state("stop response after queued cosmetic updates", lambda: all_stopped() or time.monotonic() >= deadline)
            stop_pass = all_stopped()
            print(f"After the stop behind cosmetic updates: {poses()}", flush=True)
            locomotion_pass = all(values[2].endswith(" -> walk") and float(values[5]) > 1.0
                                  and float(values[6]) > 0.5 and abs(float(values[7])) < 0.05
                                  for sample in moving_samples[1:] for values in sample.values())
            require(chat_kept_lock and locomotion_pass and stop_pass,
                    f"Chat left lock off: {chat_kept_lock}. Locomotion inputs valid: {locomotion_pass}. Burst stop reached all peers: {stop_pass}.")
        else:
            play(0)
            print("The selected real asset action entered the player render controllers on the owner and both observers.", flush=True)
        play(args.motion_walk if args.motion_walk is not None else 4)
        await_state("indefinite action reaches all clients", lambda: all(
            report(role).get("publisherAction") == report(PUBLISHER).get("motionRequested") for role in peers))
        end = report(PUBLISHER).get("publisherActionEnd")
        print(f"Indefinite authored action deadline marker: {end}.", flush=True)
        for value in (3, 7):
            client(PUBLISHER, f"motion-roaming {value}")
            await_state(f"both observers receive owner cosmetic change {value}", lambda:
                        all(report(role).get("motionRoaming") == f"{value}.0" for role in peers))
        print("Both observers received two consecutive writable roaming changes after server acknowledgement.", flush=True)
        server("motion-health 8")
        await_state("all clients receive the changed player health", lambda: health_values() == (8.0, 8.0, 8.0))
        require(initial_health == (12.0, 12.0, 12.0) and initial_max == (20.0, 20.0, 20.0),
                "Rebinding the imported public model lost the already synchronized health snapshot")
        require(end == "-1", "The indefinite authored action received a forced deadline")
    client(PUBLISHER, "local withdraw")
    await_state("both observers release imported runtime model", lambda: both_viewers(lambda state:
                state.get("publisherMode") == "LOCAL" and state.get("publisherAssembly") == "false"
                and state.get("publisherRendered") == "false"))
    await_state("sole saved body is retired after withdrawal", lambda:
                not any((work / "server").glob("**/openysm_showcase_server/saved-looks/*.look")))
    require(int(report(PUBLISHER)["up"]) == size, "Expected precisely one uploaded model body")
    origin = ("Generated large model" if args.staged_upload else
              f"Imported {args.local_model.suffix.lower() or 'folder'} model")
    path = "disk staging" if io["stagedValidations"] == "1" else "direct network chunks"
    message = (f"{origin} validated through {path} ({size} runtime bytes), rendered on both observers, "
               "and released its server file on withdrawal.")
    (work / "scenario.txt").write_text(message + "\n", encoding="utf-8")
    print(message, flush=True)


def run_restart_policy(args, work, signals, watch, reboot, rejoin_publisher, restart, marker, wait_for):
    roles = (PUBLISHER, *VIEWERS)
    ordinary, staff = VIEWERS
    global_config = work / "server/config/openysm_showcase_server-server.toml"
    config = work / "server/world/serverconfig" / global_config.name if args.migrate_policy else global_config

    def state(role):
        path = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in path.read_text().splitlines()) if path.is_file() else {}

    def get(role, key):
        return state(role).get(key, "")

    def await_state(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def action(command, role=None):
        signal, ack = (f"action-{role}", f"applied-{role}") if role else ("server-action", "server-applied")
        marker(signals, signal, command)
        path = signals / ack
        await_state(command, lambda: path.is_file() and path.read_text() == command)

    mib = 1 << 20
    hard_cap = FRAME_BYTES
    fields = ("uploadsGlobal", "uploadWindow", "pullsPerClient", "pullsGlobal")
    config_fields = ("UploadsGlobal", "UploadWindow", "PullsPerClient", "PullsGlobal")
    defaults, migrated, edited = (4, 4, 2, 16), (3, 2, 1, 5), (6, 5, 3, 24)
    expiry_days, maid_expiry_days = 14, 1

    def policy_matches(peers, packed, allow, knobs):
        expected = dict(zip(fields, map(str, knobs)))
        expected.update(maxUploadBytes=str(packed), maxPacked=str(packed or hard_cap), uploadsAllowed=str(allow).lower())
        return all(all(report.get(key) == value for key, value in expected.items())
                   for report in map(state, peers))

    def server_bodies():
        return list((work / "server").glob("**/openysm_showcase_server/saved-looks/*.look"))

    def owner_offline():
        return PUBLISHER not in (signals / "server-presence").read_text().split()

    def note(message):
        with (work / "scenario.txt").open("a", encoding="utf-8") as evidence:
            evidence.write(message + "\n")
        print(message, flush=True)

    def check_config(mb, allow, knobs):
        expected = dict(zip(config_fields, knobs), AllowUploads=allow, MaxUploadMB=mb,
                        DefaultAppearanceMode="LOCAL", DefaultMaidAppearanceMode="VANILLA", DefaultBotAppearanceMode="PUBLIC",
                        PersistAnimationState=False, PublicLookExpiryDays=expiry_days,
                        MaidDeathLookExpiryDays=maid_expiry_days)
        actual = tomllib.loads(config.read_text()).get("showcase")
        require(actual == expected, f"Expected persisted transfer settings {expected}, got {actual}")

    def check_policy(stage, mb, allow, knobs, peers=roles):
        await_state(f"{stage}: transfer policy on {', '.join(peers)}", lambda:
                    policy_matches(peers, round(mb * mib), allow, knobs))
        check_config(mb, allow, knobs)
        for role in peers:
            report = state(role)
            note(f"{stage} {role}: " + ", ".join(f"{key}={report[key]}" for key in
                 ("operator", "uploadsAllowed", "maxUploadBytes", "maxPacked", *fields)))

    def screenshot(name):
        action(f"inspect-screenshot {name}", staff)
        result = signals / f"screenshot-{staff}"
        await_state(f"{name} screenshot", lambda: result.is_file() and result.read_text() == name)

    def open_limits(stage, mb, allow, knobs):
        action(f"admin-cap {stage}", staff)
        await_state("transfer settings show the current values at 240x160", lambda:
                    get(staff, "limitsViewport") == "240x160"
                    and get(staff, "limitsInputs") == ",".join(map(str, (mb, *knobs)))
                    and get(staff, "limitsExpiryDays") == str(expiry_days)
                     and get(staff, "limitsMaidExpiryDays") == str(maid_expiry_days)
                    and get(staff, "limitsUploads") == str(allow).lower()
                    and get(staff, "limitsSaveActive") == "false")

    def edit_limits(stage, mb, allow, knobs):
        action(f"limits-edit {str(allow).lower()} {mb} {' '.join(map(str, knobs))} {stage}", staff)

    def save_limits(stage, mb, allow, knobs):
        before = int(get(staff, "pages"))
        edit_limits(stage, mb, allow, knobs)
        action(f"limits-save {stage}", staff)
        await_state(f"{stage}: OP save acknowledged", lambda:
                    int(get(staff, "pages")) == before + 1 and get(staff, "managerStatus") == "updated"
                    and get(staff, "limitsExpiryDays") == str(expiry_days)
                     and get(staff, "limitsMaidExpiryDays") == str(maid_expiry_days)
                    and get(staff, "limitsSaveActive") == "false")
        check_policy(stage, mb, allow, knobs)

    def raw_cap_probe(role, stage, target, status, expected_cap=None):
        before = int(get(role, "pages"))
        baseline = "" if expected_cap is None else f" {expected_cap}"
        action(f"set-cap-raw {target} {stage}{baseline}", role)
        await_state(f"{stage}: wire change request returned {status}", lambda:
                    int(get(role, "pages")) == before + 1 and get(role, "managerStatus") == status
                    and get(role, "managerProbeId") == get(role, "managerWireId"))

    def uploads_active(allow):
        marker_file = signals / "server-uploads-allowed"
        return marker_file.is_file() and marker_file.read_text() == str(allow).lower()

    def set_uploads(allow):
        text = config.read_text()
        old = f"AllowUploads = {str(not allow).lower()}"
        require(text.count(old) == 1, "Expected one active upload switch")
        temporary = config.with_suffix(".fixture-tmp")
        require(config.resolve() == config and config.is_relative_to(work) and temporary.resolve() == temporary,
                "Fixture config path escaped the test instance")
        temporary.write_text(text.replace(old, f"AllowUploads = {str(allow).lower()}"), encoding="utf-8")
        temporary.replace(config)
        await_state(f"server applies AllowUploads = {str(allow).lower()}", lambda: uploads_active(allow))

    def upload_denied(stage):
        action(f"public {stage}", staff)
        await_state("ordinary test peer can enter Public", lambda: get(staff, "viewerBKind") == "DEFAULT")
        before = state(staff)
        action(f"select {stage}", staff)
        await_state("disabled policy blocks a new selection", lambda: get(staff, "clientStatus") == "uploads_disabled")
        require(get(staff, "offers") == before["offers"] and get(staff, "up") == before["up"]
                and get(staff, "operator") == "false", "Disabled selection sent a new offer or model bytes")
        action(f"local {stage}", staff)
        await_state("ordinary test peer returned to Local", lambda: get(staff, "clientMode") == "LOCAL")

    initial_mb, initial_allow, initial_knobs = (0.75, False, migrated) if args.migrate_policy else (DEFAULT_UPLOAD_MB, True, defaults)
    check_policy("initial", initial_mb, initial_allow, initial_knobs)
    await_state("server reads the default or explicitly migrated upload switch", lambda: uploads_active(initial_allow))
    scope, address = (get(PUBLISHER, key) for key in ("serverScope", "serverAddress"))
    action("stage")
    if args.migrate_policy:
        fallback = tomllib.loads(global_config.read_text())["showcase"]
        require(fallback["MaxUploadMB"] == 1.0 and fallback["AllowUploads"] is False
                and tuple(fallback[key] for key in config_fields) == migrated,
                "Global fallback cap, upload switch or transfer knobs were not preserved")
        upload_denied("migrated-switch")
        require(not server_bodies(), "An upload was saved despite the closed switch")
        set_uploads(True)
        check_policy("migrated-reload", initial_mb, True, initial_knobs)
        note("The legacy world override took precedence, converted 786432 bytes to 0.75 MB, and retained the upload switch and four non-default transfer settings.")
    action("public", PUBLISHER)
    await_state("ordinary publisher starts with public default", lambda: get(PUBLISHER, "publisherKind") == "DEFAULT")
    action("select pre-restart", PUBLISHER)
    await_state("ordinary player publishes a saved custom model", lambda: get(PUBLISHER, "publisherKind") == "CUSTOM"
                and len(server_bodies()) == 1)
    (old_body,) = server_bodies()
    report = state(PUBLISHER)
    model, texture, digest = (report[key] for key in ("publisherModel", "publisherTexture", "publisherSha"))
    size = int(report["publisherBytes"])
    require(size > LOW_UPLOAD_BYTES and report["up"] == str(size) and report["operator"] == "false",
            "Ordinary publisher did not send the full fixture above the forthcoming cap")

    set_uploads(False)
    check_policy("closed-reload", initial_mb, False, initial_knobs)
    upload_denied("closed-switch")
    require(server_bodies() == [old_body] and get(PUBLISHER, "publisherSha") == digest,
            "Closing the upload switch changed the approved appearance")
    note("Ordinary publication succeeded with uploads enabled. Reloading the closed switch blocked a new selection and preserved the approved appearance.")

    action("op")
    await_state("ViewerB can manage saved looks", lambda: get(staff, "operator") == "true")
    action("model-menu cap", staff)
    await_state("home panel is loaded", lambda: get(staff, "adminEntry") == "true")
    screenshot("renderer-version")
    action("admin-open cap", staff)
    await_state("transfer settings belong to a loaded administration page", lambda:
                get(staff, "roster") == f"Publisher:true:CUSTOM:{model}")
    open_limits("before-edit", initial_mb, False, initial_knobs)
    screenshot("transfer-limits")
    save_limits("max-cap", 128, True, edited)
    save_limits("disabled-cap", 0, True, edited)

    wire_pages = int(get(staff, "pages"))
    unchanged_config = config.read_bytes()
    invalid = (("over-cap", "128.125", edited), ("negative-cap", "-1", edited),
               ("nonnumeric-cap", "NaN", edited), ("uploads-global", 0, (33, *edited[1:])),
               ("upload-window", 0, (edited[0], 0, *edited[2:])),
               ("pulls-per-client", 0, (*edited[:2], 9, edited[3])),
               ("pulls-global", 0, (*edited[:3], 65)))
    for stage, mb, knobs in invalid:
        # Flip the toggle in the draft so Save would be enabled if the invalid field were ignored.
        edit_limits(stage, mb, False, knobs)
        action(f"limits-try-invalid {stage}", staff)
    edit_limits("invalid-expiry", 0, False, edited)
    action("limits-expiry 36501", staff)
    action("limits-try-invalid expiry", staff)
    action(f"limits-expiry {expiry_days}", staff)
    action("limits-maid-expiry 36501", staff)
    action("limits-try-invalid maid-expiry", staff)
    action(f"limits-maid-expiry {maid_expiry_days}", staff)
    # A reply to this later request fences any earlier replies on the same connection.
    raw_cap_probe(staff, "stale-baseline", LOW_UPLOAD_BYTES, "limits_changed", 128 * mib)
    require(int(get(staff, "pages")) == wire_pages + 1 and config.read_bytes() == unchanged_config
            and policy_matches(roles, 0, True, edited), "An invalid or stale edit changed the policy or config")

    raw_cap_probe(ordinary, "ordinary-limit-change", LOW_UPLOAD_BYTES, "denied")
    require(get(ordinary, "rows") == "0" and config.read_bytes() == unchanged_config
            and policy_matches(roles, 0, True, edited), "Ordinary wire change exposed the roster or changed the policy")
    note("At 240x160 the OP edited each control. Invalid drafts disabled Save and left the policy and config unchanged. The server denied an ordinary wire change and rejected a stale OP baseline.")

    save_limits("fractional-cap", 0.125, True, edited)
    maid_expiry_days = 0
    action(f"limits-maid-expiry {maid_expiry_days}", staff)
    save_limits("maid-expiry-disabled", 0.125, True, edited)
    note("At 240x160 maid expiry defaulted to 1, rejected out-of-range input, and saved 0 independently of the player's 14 days.")
    expiry_days = 0
    action(f"limits-expiry {expiry_days}", staff)
    save_limits("expiry-disabled", 0.125, True, edited)

    action("public", ordinary)
    await_state("second ordinary player starts with public default", lambda: get(ordinary, "viewerAKind") == "DEFAULT")
    action("select over-cap", ordinary)
    await_state("ordinary client's oversized fixture is rejected", lambda: get(ordinary, "clientStatus") == "upload_limit")
    rejected = state(ordinary)
    require(rejected.get("offers") == rejected.get("up") == "0" and server_bodies() == [old_body],
            f"Oversized selection sent {rejected.get('offers')} offers and {rejected.get('up')} bytes. "
            f"Saved files after rejection: {server_bodies()}")


    save_limits("uploads-off", 0.125, False, edited)
    action("limits-back before-reboot", staff)
    await_state("Back returns to server management", lambda: get(staff, "adminScreen") == "true")
    action("menu-close cap", staff)

    def matches_original(role):
        report = state(role)
        return (report.get("publisherKind") == "CUSTOM" and report.get("publisherMode") == "PUBLIC"
                and report.get("publisherModel") == model and report.get("publisherTexture") == texture
                and report.get("publisherSha") == digest)

    # ViewerA is cold. ViewerB stays in the Nether and must use inspection after restart.
    action("near-viewer-a before-reboot")
    await_state("cold observer downloads and renders the grandfathered body", lambda:
                matches_original(ordinary) and get(ordinary, "publisherRendered") == "true"
                and get(ordinary, "down") == str(size))
    note(f"The OP size control saved 0.125 MB ({LOW_UPLOAD_BYTES} bytes). A new {size}-byte selection failed without uploading, and the original body still downloaded and rendered.")

    action("deop")
    await_state("staff will reconnect with ordinary permissions", lambda: get(staff, "operator") == "false")
    (world_scope,) = (work / "server").glob("*/openysm_showcase_server/server-scope")
    require(world_scope.read_text() == scope, "Server scope does not match its existing world file")

    (owner_record,) = old_body.parent.glob("*.json")
    allowed_names = {PUBLISHER, owner_record.stem} if args.migrate_policy else {PUBLISHER}

    def offline_row_name():
        name, sep, details = get(staff, "roster").partition(":")
        return name if sep and name in allowed_names and details == f"false:CUSTOM:{model}" else ""

    def age_record_while_permanent():
        record = json.loads(owner_record.read_text())
        require(record.get("lastOnlineMillis", 0) > 0, "Fixture must record the player's online activity")
        # Simulate inactivity without touching the runtime clock or the user's saves.
        record["lastOnlineMillis"] -= 30 * 86_400_000
        if args.migrate_policy:
            # A legacy record and its vanilla name cache may both lack the display name.
            require(record.pop("name") == PUBLISHER, "Fixture saved record lacks the publisher name")
        owner_record.write_text(json.dumps(record), encoding="utf-8")

    signals, watch = reboot(age_record_while_permanent)
    check_policy("restarted", 0.125, False, edited, VIEWERS)
    await_state("disabled upload switch persists across server restart", lambda: uploads_active(False))
    require(all(get(role, "serverScope") == scope for role in VIEWERS) and world_scope.read_text() == scope,
            "Restart did not reopen the same dedicated world identity")
    require(server_bodies() == [old_body] and hashlib.sha256(old_body.read_bytes()).hexdigest() == digest
            and owner_offline(), "Restart did not retain the approved offline body")
    # Before the original owner or OP opens the retained body, another UUID uploads identical bytes.
    # Only the live fixture config is changed here; restore the tested policy before the roster checks.
    before = config.read_text()
    def write_fixture_config(text):
        temporary = config.with_suffix(".fixture-tmp")
        require(config.resolve() == config and config.is_relative_to(work) and temporary.resolve() == temporary,
                "Fixture config path escaped the test instance")
        temporary.write_text(text, encoding="utf-8")
        temporary.replace(config)
    require(before.count("MaxUploadMB = 0.125") == before.count("AllowUploads = false") == 1,
            "Expected the tested policy before enabling the cold shared upload")
    write_fixture_config(before.replace("MaxUploadMB = 0.125", "MaxUploadMB = 8.0").replace("AllowUploads = false", "AllowUploads = true"))
    check_policy("allow-cold-shared-upload", 8, True, edited, VIEWERS)
    action("public cold-shared", ordinary)
    await_state("second account enters Public before the cold upload", lambda: get(ordinary, "viewerAKind") == "DEFAULT")
    action("select cold-shared", ordinary)
    await_state("second account's identical package publishes before the first account logs in", lambda:
                get(ordinary, "viewerAKind") == "CUSTOM" and get(ordinary, "viewerASha") == digest)
    require(server_bodies() == [old_body] and owner_offline(), "The cold identical upload did not share its original file")
    action("local cold-shared", ordinary)
    await_state("second account withdraws only its own saved look", lambda:
                get(ordinary, "clientMode") == "LOCAL" and list(old_body.parent.glob("*.json")) == [owner_record])
    require(server_bodies() == [old_body], "Second account withdrawal removed the first account's body")
    write_fixture_config(before)
    check_policy("restore-tested-policy", 0.125, False, edited, VIEWERS)
    note("A second UUID published the same bytes after a cold server restart while the original owner remained offline. One body remained, including after the second account withdrew.")
    action("stress-away offline-preview")
    await_state("both observers are in the Nether without the publisher entity", lambda:
                all(get(role, "dimension") == "minecraft:the_nether" and get(role, "inLevel") == "false" for role in VIEWERS))

    action("op")
    await_state("staff gets management permissions after server restart", lambda: get(staff, "operator") == "true")
    action("model-menu offline", staff)
    action("admin-open offline", staff)
    await_state("OP sees the sole saved player while offline", offline_row_name)
    row_name = offline_row_name()
    open_limits("after-restart", 0.125, False, edited)
    note("The OP expiry field at 240x160 showed the default, rejected 36501, saved 0 by itself, and still showed 0 after restart.")
    action("limits-back after-restart", staff)
    await_state("Back returns to the loaded offline roster", lambda: get(staff, "adminScreen") == "true")
    saved_revision = int(get(staff, "managerCustomRevision"))
    require(saved_revision > 0 and get(staff, "down") == "0", "Roster had an invalid version or preloaded an unselected body")

    action("manage offline", ordinary)
    await_state("ordinary player cannot list offline saved players", lambda: get(ordinary, "managerStatus") == "denied")
    action("inspect-raw offline", ordinary)
    await_state("ordinary offline inspection request is denied", lambda:
                get(ordinary, "inspectionProbeId") == get(ordinary, "inspectionWireId")
                and get(ordinary, "inspectionWireStatus") == "denied")
    require(get(ordinary, "inspectionWireLook") == "false" and get(ordinary, "rows") == "0",
            "Ordinary player learned offline appearance data")
    action(f"pull-inspection 1000005 {saved_revision}", ordinary)
    await_state("ordinary player cannot pull the offline body via inspection", lambda:
                get(ordinary, "failedId") == "1000005" and get(ordinary, "failedStatus") == "denied")
    action(f"revoke {saved_revision} offline", ordinary)
    await_state("ordinary player cannot revoke the offline model", lambda:
                get(ordinary, "pages") == "2" and get(ordinary, "managerStatus") == "denied")
    require(get(ordinary, "down") == "0" and get(ordinary, "publisherKind") == "NONE" and old_body.is_file(),
            "An ordinary observer received or removed the offline appearance")

    action(f"inspect-row {row_name[:8]} offline", staff)
    await_state("OP receives, assembles and draws the selected offline body on a detached avatar", lambda:
                get(staff, "inspectionSha") == digest and get(staff, "inspectionRevision") == str(saved_revision)
                and get(staff, "previewModel") == "true" and get(staff, "previewTexture") == texture
                and bool(get(staff, "previewAvatar")) and get(staff, "previewAvatar") != get(staff, "inspectionOwner"))
    require(owner_offline() and get(staff, "inLevel") == "false" and get(staff, "publisherKind") == "NONE"
            and get(staff, "down") == str(size) and get(staff, "pulls") == get(staff, "inspectionPulls"),
            "Offline preview was served through ordinary world tracking or did not download exactly its selected body")
    screenshot("offline")
    action("admin-close offline", staff)
    action("menu-close offline", staff)
    note("After restart the OP found the offline saved owner and rendered its exact model through inspection from the Nether. An ordinary player was denied listing, inspection, pull, and revoke.")

    rejoin_publisher()
    check_policy("owner-rejoined", 0.125, False, edited, (PUBLISHER,))
    await_state("owner restores the retained appearance above the current cap", lambda:
                policy_matches((PUBLISHER,), LOW_UPLOAD_BYTES, False, edited) and get(PUBLISHER, "clientMode") == "PUBLIC"
                and matches_original(PUBLISHER))
    require((get(PUBLISHER, "serverScope"), get(PUBLISHER, "serverAddress")) == (scope, address),
            "Publisher rejoined a different world or address")
    action("near post-restart")
    await_state("both observers render the restored appearance", lambda:
                all(matches_original(role) and get(role, "publisherRendered") == "true" for role in VIEWERS))
    require(server_bodies() == [old_body] and get(PUBLISHER, "offers") == get(PUBLISHER, "up") == "0",
            "New owner session reuploaded or replaced the verified body")
    note("The owner restored the stored appearance above the new cap with zero reupload.")

    def revoke_while_offline():
        require(owner_offline(), "Expected owner to disconnect before revocation")
        action("model-menu revoke", staff)
        action("admin-open revoke", staff)
        await_state("the relogged owner is now offline with the same saved revision", lambda:
                    bool(offline_row_name())
                    and get(staff, "managerCustomRevision") == str(saved_revision))
        action(f"revoke {saved_revision - 1} operator", staff)
        await_state("stale revocation is denied", lambda: get(staff, "managerStatus") == "stale")
        require(old_body.is_file() and owner_offline(), "Stale revision removed the offline body")
        action(f"inspect-row {offline_row_name()[:8]} revoke", staff)
        action("admin-revoke open", staff)
        action("admin-revoke confirm", staff)
        await_state("OP revokes the disconnected owner and retires the last body", lambda:
                    get(staff, "managerStatus") == "revoked" and get(staff, "roster") == "" and not server_bodies())

    restart(PUBLISHER, revoke_while_offline, suffix="-revoked-reconnect")
    await_state("cold owner with stale saved preference falls back to Public default", lambda:
                policy_matches((PUBLISHER,), LOW_UPLOAD_BYTES, False, edited) and get(PUBLISHER, "clientMode") == "PUBLIC"
                and get(PUBLISHER, "publisherKind") == "DEFAULT" and get(PUBLISHER, "localSource") == "true"
                and get(PUBLISHER, "clientStatus") == "restore_unavailable"
                and get(PUBLISHER, "selfModel") == get(PUBLISHER, "publisherModel"))
    action("near post-revoke")
    await_state("both observers see the original owner's public default", lambda:
                all(get(role, "publisherKind") == "DEFAULT" for role in VIEWERS))
    require(get(PUBLISHER, "offers") == get(PUBLISHER, "up") == "0" and not server_bodies(),
            "A stale preference republished the revoked appearance")
    note("The OP revoked the model while its owner was offline. The owner's next login kept Public mode and returned to the default with zero offers or upload bytes.")

    write_fixture_config(before.replace("MaxUploadMB = 0.125", "MaxUploadMB = 8.0")
                         .replace("AllowUploads = false", "AllowUploads = true"))
    check_policy("republish-before-expiry", 8, True, edited)
    action("select automatic-expiry", PUBLISHER)
    await_state("republished body is saved before the inactivity test", lambda:
                matches_original(PUBLISHER) and owner_record.is_file() and bool(server_bodies()))

    def enable_expiry_while_stopped():
        record = json.loads(owner_record.read_text())
        require(record.get("lastOnlineMillis", 0) > 0, "Re-published record is missing its activity timestamp")
        record["lastOnlineMillis"] -= 30 * 86_400_000
        owner_record.write_text(json.dumps(record), encoding="utf-8")
        current = config.read_text()
        require(current.count("PublicLookExpiryDays = 0") == 1, "Expected permanent expiry before switching the fixture")
        write_fixture_config(current.replace("PublicLookExpiryDays = 0", "PublicLookExpiryDays = 14"))

    signals, watch = reboot(enable_expiry_while_stopped)
    await_state("offline owner's expired record and sole body are retired before login", lambda:
                owner_offline() and not owner_record.exists() and not server_bodies())
    rejoin_publisher()
    await_state("expired automatic restore falls back to the public default", lambda:
                get(PUBLISHER, "clientMode") == "PUBLIC" and get(PUBLISHER, "publisherKind") == "DEFAULT"
                and get(PUBLISHER, "clientStatus") == "restore_unavailable")
    action("near post-expiry")
    await_state("observers see the public default after automatic expiry", lambda:
                all(get(role, "publisherKind") == "DEFAULT" for role in VIEWERS))
    require(get(PUBLISHER, "offers") == get(PUBLISHER, "up") == "0" and not server_bodies(),
            "Expired appearance was automatically republished")
    note("An aged fixture survived restart with expiry 0. With expiry set back to 14, the server independently revoked the aged record before login; the owner and observers saw the public default without a new offer or upload.")


def run_default_mode(args, work, signals, watch, reboot, rejoin_publisher, restart, marker, wait_for):
    editor, staff = VIEWERS
    roles = (PUBLISHER, *VIEWERS)
    owners = dict(zip(roles, ("publisher", "viewerA", "viewerB")))
    config = work / "server/config/openysm_showcase_server-server.toml"

    def state(role):
        path = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in path.read_text().splitlines()) if path.is_file() else {}

    def get(role, key):
        return state(role).get(key, "")

    def wait(description, predicate):
        wait_for(description, predicate, watch, args.timeout)

    def action(command, role=None):
        signal, ack = (f"action-{role}", f"applied-{role}") if role else ("server-action", "server-applied")
        marker(signals, signal, command)
        path = signals / ack
        wait(command, lambda: path.is_file() and path.read_text() == command)

    def note(message):
        with (work / "scenario.txt").open("a", encoding="utf-8") as evidence:
            evidence.write(message + "\n")
        print(message, flush=True)

    def settings(mode, cap, peers=roles, bot_mode="PUBLIC"):
        wait(f"default {mode} and {cap} MB in all policies", lambda: all(
            get(role, "policyDefaultMode") == mode and get(role, "maxUploadBytes") == str(cap << 20)
            for role in peers))
        actual = tomllib.loads(config.read_text())["showcase"]
        require(actual == dict(DefaultAppearanceMode=mode, DefaultMaidAppearanceMode="VANILLA", DefaultBotAppearanceMode=bot_mode,
                               AllowUploads=True, MaxUploadMB=cap, PersistAnimationState=False, PublicLookExpiryDays=14,
                               MaidDeathLookExpiryDays=1, UploadsGlobal=4, UploadWindow=4, PullsPerClient=2, PullsGlobal=16),
                f"Unexpected TOML settings: {actual}")

    def mode_is(role, mode, kind="VANILLA"):
        report = state(role)
        owner = owners[role]
        return (report.get("clientMode") == report.get("selfWireMode") == mode
                and report.get("selfWireKind") == kind
                and (mode != "PUBLIC" or (report.get(owner + "Mode") == mode and report.get(owner + "Kind") == kind)))

    def read_preference(role):
        directory = work / role / "config/openysm_showcase_client/preferences/server-appearances"
        files = list(directory.glob("*.json"))
        require(len(files) <= 1, f"Unexpected extra preferences for {role}: {files}")
        return json.loads(files[0].read_text()) if files else None

    def no_publication(role):
        report = state(role)
        require(report["offers"] == report["up"] == "0", f"{role} sent a model offer or upload")

    def wait_default_public():
        wait("untoggled publisher uses the server model and texture", lambda:
             mode_is(PUBLISHER, "PUBLIC", "DEFAULT") and get(PUBLISHER, "retainedLocalChoice") == "true"
             and get(PUBLISHER, "publisherModel") == get(PUBLISHER, "defaultModel") == get(PUBLISHER, "selfModel")
             and get(PUBLISHER, "publisherTexture") == get(PUBLISHER, "defaultTexture") == get(PUBLISHER, "selfTexture"))
        no_publication(PUBLISHER)
        require(read_preference(PUBLISHER) is None and get(PUBLISHER, "publicSelects") == "0",
                "Automatic Public wrote a scoped preference or sent an explicit Public selection")

    def open_limits(role, stage, mode, cap):
        action(f"model-menu {stage}", role)
        wait(f"OP {role} sees management", lambda: get(role, "adminEntry") == "true")
        previous = int(get(role, "managerAcceptedId"))
        action(f"admin-open {stage}", role)
        wait(f"{role} receives the current settings baseline", lambda:
             int(get(role, "managerAcceptedId")) > previous and get(role, "managerDefaultMode") == mode)
        action(f"admin-cap {stage}", role)
        wait(f"{role} sees the settings controls at 240x160", lambda:
             get(role, "limitsViewport") == "240x160" and get(role, "limitsDefaultMode") == mode
             and get(role, "limitsInputs") == f"{cap},4,4,2,16" and get(role, "limitsModeActive") == "true"
             and get(role, "limitsSaveActive") == "false")

    def save(role, stage, status, mode, cap):
        before = int(get(role, "pages"))
        action(f"limits-save {stage}", role)
        wait(f"{role} receives {status} and displays the settings baseline", lambda:
             int(get(role, "pages")) == before + 1 and get(role, "managerStatus") == status
             and get(role, "managerDefaultMode") == mode and get(role, "limitsDefaultMode") == mode
             and get(role, "limitsInputs") == f"{cap},4,4,2,16" and get(role, "limitsSaveActive") == "false")

    wait("current peers start in Local", lambda: all(
        get(role, "protocolGeneration") == PUBLIC_GENERATION and get(role, "policyDefaultMaidMode") == "VANILLA"
        and mode_is(role, "LOCAL") for role in roles))
    settings("LOCAL", DEFAULT_UPLOAD_MB)
    wait("the retained local source is indexed", lambda: get(PUBLISHER, "localSource") == "true")
    action("seed-local-choice", PUBLISHER)
    wait("validated retained local source and texture", lambda: get(PUBLISHER, "retainedLocalChoice") == "true")
    require(all(read_preference(role) is None for role in roles), "Automatic Local wrote a scoped preference")

    action("model-menu ordinary", PUBLISHER)
    wait("ordinary player opens the real model menu", lambda: get(PUBLISHER, "modelMenu") == "without-auth")
    require(get(PUBLISHER, "adminEntry") == "false", "An ordinary player saw the OP settings entry")
    action("set-default-mode-raw VANILLA ordinary", PUBLISHER)
    wait("ordinary setter is denied on the wire", lambda: get(PUBLISHER, "managerStatus") == "denied"
         and get(PUBLISHER, "managerWireId") == get(PUBLISHER, "managerProbeId"))
    require(get(PUBLISHER, "rows") == "0", "The denied request exposed management rows")
    action("menu-close ordinary", PUBLISHER)
    settings("LOCAL", DEFAULT_UPLOAD_MB)
    note("Local is the default. An ordinary client saw no operator entry and its wire edit was denied.")

    action("op")
    action("op-viewer-a")
    open_limits(staff, "first-editor", "LOCAL", DEFAULT_UPLOAD_MB)
    for mode in ("VANILLA", "PUBLIC"):
        action(f"limits-bot-mode {mode} bot-default", staff)
        wait(f"real bot mode control selected {mode}", lambda:
             get(staff, "limitsBotMode") == mode and get(staff, "limitsSaveActive") == "true")
        save(staff, f"bot-{mode}", "updated", "LOCAL", DEFAULT_UPLOAD_MB)
        settings("LOCAL", DEFAULT_UPLOAD_MB, bot_mode=mode)
    note("OP saved Vanilla then Public via the bot control at 240x160. Player and maid defaults were unchanged.")
    open_limits(editor, "second-editor", "LOCAL", DEFAULT_UPLOAD_MB)
    action("limits-edit true 10 4 4 2 16 stale-cap", editor)
    action("limits-mode PUBLIC first-default", staff)
    save(staff, "first-default", "updated", "PUBLIC", DEFAULT_UPLOAD_MB)
    settings("PUBLIC", DEFAULT_UPLOAD_MB)
    unchanged = config.read_bytes()
    save(editor, "stale-cap", "limits_changed", "PUBLIC", DEFAULT_UPLOAD_MB)
    require(config.read_bytes() == unchanged and all(mode_is(role, "LOCAL") for role in roles),
            "A stale transfer edit overwrote the mode, or a live session changed modes")

    restart(PUBLISHER, suffix="-public-default")
    wait_default_public()
    action("stage")
    action("near public-default")
    wait("both observers receive the server's default appearance", lambda: all(
        get(role, "publisherMode") == "PUBLIC" and get(role, "publisherKind") == "DEFAULT"
        and get(role, "publisherModel") == get(role, "defaultModel")
        and get(role, "publisherTexture") == get(role, "defaultTexture") for role in VIEWERS))
    action("model-menu implicit-public", PUBLISHER)
    wait("the retained local model card can be picked", lambda: get(PUBLISHER, "modelRootCards") == "1")
    action("experience-pick local implicit-public", PUBLISHER)
    wait("first custom card requests consent", lambda: get(PUBLISHER, "publicConfirm") == "true")
    wait_default_public()
    action("look-cancel implicit-public", PUBLISHER)
    wait("discarded consent prompt closes", lambda: get(PUBLISHER, "publicConfirm") == "false")
    wait_default_public()
    action("menu-close implicit-public", PUBLISHER)
    note("A reconnect with no saved mode used the server's Public model despite a valid retained local model. Picking the local card and cancelling consent sent zero offers and zero upload bytes.")

    # The dimension changes used for tracking close the editor screens.
    open_limits(editor, "transfer-editor", "PUBLIC", DEFAULT_UPLOAD_MB)
    open_limits(staff, "mode-editor", "PUBLIC", DEFAULT_UPLOAD_MB)
    action("limits-edit true 12 4 4 2 16 new-cap", editor)
    action("limits-mode VANILLA stale-mode", staff)
    save(editor, "new-cap", "updated", "PUBLIC", 12)
    settings("PUBLIC", 12)
    unchanged = config.read_bytes()
    save(staff, "stale-mode", "limits_changed", "PUBLIC", 12)
    require(config.read_bytes() == unchanged, "A stale mode edit rewrote transfer settings")
    note("Two simultaneous operator screens proved that a change to either field invalidates the full stale draft and reloads both controls.")

    action("limits-back explicit-vanilla", editor)
    action("look-menu explicit-vanilla", editor)
    action("look-mode vanilla explicit-vanilla", editor)
    wait("explicit Vanilla was saved", lambda: mode_is(editor, "VANILLA"))
    require(read_preference(editor) == {"mode": "VANILLA"}, "Explicit Vanilla did not persist")
    action("deop-viewer-a")
    wait("the second operator is demoted", lambda: get(editor, "operator") == "false")
    restart(editor, suffix="-saved-vanilla")
    wait("saved Vanilla overrides the Public server default", lambda:
         get(editor, "policyDefaultMode") == "PUBLIC" and mode_is(editor, "VANILLA"))
    no_publication(editor)

    action("look-menu explicit-public", editor)
    action("look-mode public explicit-public", editor)
    action("look-confirm explicit-public", editor)
    wait("explicit Public is acknowledged", lambda: mode_is(editor, "PUBLIC", "DEFAULT"))
    action("model-menu saved-directory", editor)
    wait("server directory card is in the model menu", lambda: get(editor, "defaultModeDirectoryCard") == "true")
    action("experience-pick directory saved-directory", editor)
    wait("ordinary player selected a server folder", lambda:
         mode_is(editor, "PUBLIC", "DIRECTORY") and get(editor, "viewerAModel") == "directory-fixture")
    folder = read_preference(editor)
    require(folder is not None and folder["mode"] == "PUBLIC" and folder["choice"]["model"] == "directory-fixture",
            "Public server-folder choice was not saved")
    no_publication(editor)

    action("limits-mode VANILLA combined-edit", staff)
    action("limits-edit true 6 4 4 2 16 combined-edit", staff)
    save(staff, "combined-edit", "updated", "VANILLA", 6)
    settings("VANILLA", 6)
    require(mode_is(editor, "PUBLIC", "DIRECTORY") and mode_is(staff, "LOCAL"), "Combined save changed an active mode")
    wait_default_public()
    action("limits-back explicit-local", staff)
    action("look-menu explicit-local", staff)
    action("look-mode vanilla explicit-local", staff)
    wait("staff selects a different mode", lambda: mode_is(staff, "VANILLA"))
    action("look-mode local explicit-local", staff)
    wait("staff explicitly selects Local", lambda: mode_is(staff, "LOCAL"))
    require(read_preference(staff) == {"mode": "LOCAL"}, "Explicit Local did not persist")

    restart(PUBLISHER, suffix="-vanilla-default")
    wait("untoggled publisher picks up Vanilla on the next connection", lambda:
         mode_is(PUBLISHER, "VANILLA") and get(PUBLISHER, "selfVanilla") == "true"
         and get(PUBLISHER, "retainedLocalChoice") == "true")
    no_publication(PUBLISHER)
    require(read_preference(PUBLISHER) is None, "Automatic Vanilla wrote a scoped preference")
    restart(editor, suffix="-saved-directory")
    wait("saved Public overrides Vanilla and restores the same server folder and texture", lambda:
         mode_is(editor, "PUBLIC", "DIRECTORY") and get(editor, "viewerAModel") == get(editor, "selfModel") == "directory-fixture"
         and get(editor, "viewerATexture") == get(editor, "selfTexture") == folder["choice"]["texture"])
    no_publication(editor)

    action("model-menu saved-custom", editor)
    wait("ordinary player's local card is in the model menu", lambda: get(editor, "modelRootCards") == "1")
    action("experience-pick local saved-custom", editor)
    wait("ordinary player explicitly publishes the local folder", lambda:
         mode_is(editor, "PUBLIC", "CUSTOM") and get(editor, "viewerAModel") == "showcase-fixture")
    digest, texture, packed = (get(editor, "viewerA" + key) for key in ("Sha", "Texture", "Bytes"))
    custom = read_preference(editor)
    require(custom is not None and custom["choice"]["packageHash"] == digest and len(digest) == 64
            and int(packed) > 0 and get(editor, "up") == packed and get(editor, "offers") == "1",
            "Explicit Public did not save and upload exactly one approved custom body")
    note("Saved Vanilla overrode Public. Saved Public overrode Vanilla and restored the server folder and texture before the ordinary player explicitly published a custom model.")

    action("deop")
    wait("staff is demoted before the dedicated reboot", lambda: get(staff, "operator") == "false")
    scope = get(PUBLISHER, "serverScope")
    signals, watch = reboot()
    settings("VANILLA", 6, VIEWERS)
    rejoin_publisher()
    settings("VANILLA", 6)
    wait("all three modes resolve from the restarted world and saved personal choices", lambda:
         mode_is(PUBLISHER, "VANILLA") and get(PUBLISHER, "selfVanilla") == "true" and mode_is(staff, "LOCAL")
         and mode_is(editor, "PUBLIC", "CUSTOM") and get(editor, "viewerASha") == digest
         and get(editor, "selfModel") == "showcase-fixture"
         and get(editor, "viewerATexture") == get(editor, "selfTexture") == texture)
    require(all(get(role, "serverScope") == scope for role in roles)
            and read_preference(PUBLISHER) is None and read_preference(staff) == {"mode": "LOCAL"}
            and read_preference(editor) == custom, "Dedicated restart changed the world identity or a saved preference")
    for role in roles:
        no_publication(role)
    note("The dedicated JVM reopened the same world with Vanilla and the 6 MB limit from TOML. The untoggled player followed Vanilla, the saved Local player stayed Local, and the saved Public custom model restored with zero reupload.")

    action("force-directory-fixture")
    wait("the operator's directory override is applied", lambda: get(editor, "selfWireKind") == "FORCED_DIRECTORY")
    restart(editor, suffix="-forced-directory")
    wait("the directory handshake preserves the operator's override across reconnect", lambda:
         get(editor, "selfWireKind") == "FORCED_DIRECTORY" and get(editor, "selfModel") == "directory-fixture")
    action("clear-directory-fixture")
    wait("the operator can explicitly clear the override", lambda: get(editor, "selfWireKind") != "FORCED_DIRECTORY")
    note("A persisted administrator override survived a fresh client and was cleared by the administrator.")


def make_maid_models(instance, sound):
    for name, seed, cubes in (("maid-a", 1206, 2), ("maid-b", 1208, 1)):
        make_model(instance, name=name, size=32, seed=seed, with_action=True, alternate_texture=True,
                   storage="openysm_showcase_client")
        folder = instance / "config/openysm_showcase_client/models/custom" / name
        support = "seat_group" if name == "maid-a" else "hips"
        foot_base_y = 0 if name == "maid-a" else 2
        for filename in ("main.json", "arm.json"):
            path = folder / filename
            geometry = json.loads(path.read_text())
            bones = geometry["minecraft:geometry"][0]["bones"]
            bone = bones[0]
            bone["name"] = "replay_probe"
            bone["pivot"] = [0, 14, 0]
            bone["cubes"][0]["origin"] = [-4, 10, -4]
            if cubes == 2:
                bone["cubes"].append({"origin": [4, 13, -2], "size": [6, 4, 4], "uv": [0, 0]})
            bones.append({"name": "foot_probe", "pivot": [0, foot_base_y, 0],
                          "cubes": [{"origin": [-1, foot_base_y, -1], "size": [2, 1, 2], "uv": [0, 0]}]})
            bones.append({"name": support, "pivot": [0, 12, 0],
                          "cubes": [{"origin": [-2, 10, -2], "size": [4, 4, 4], "uv": [0, 0]}]})
            if name == "maid-a":
                bones.append({"name": "SeatLocator", "parent": support, "pivot": [0, 10, 0]})
            for probe in ("health_probe", "jump_probe", "roaming_probe", "number_probe", "string_probe",
                          "maid_child_probe", "fallback_child_probe", "dotted_root_probe", "shadowed_probe"):
                bones.append({"name": probe, "pivot": [0, 0, 0]})
            path.write_text(json.dumps(geometry))
        extra_path = folder / "extra.animation.json"
        extra = json.loads(extra_path.read_text())
        for clip in extra["animations"].values():
            clip["bones"]["replay_probe"] = clip["bones"].pop("head")
        extra["animations"]["extra1"].update({"loop": "hold_on_last_frame",
            "bones": {"replay_probe": {"rotation": {"0.0": [0, 0, 20], "2.0": [0, 0, 164]}}},
            "sound_effects": {"0.0": {"effect": "maid_fixture_hold"}}})
        (folder / "sounds").mkdir()
        (folder / "sounds/maid_fixture_hold.ogg").write_bytes(sound)

        def pose_roll(offset):
            return ["v.maid_fixture_sync_angle", 0, f"{offset} + 25 * v.maid_fixture_pose"]

        extra["animations"]["extra2"]["bones"]["replay_probe"]["rotation"] = {
            "0.0": pose_roll(120), "1.0": pose_roll(140), "2.0": pose_roll(120)}
        # The checkbox is an assignable value in the authored schema. Its first enabled
        # timeline crossing emits one event without coupling the reply to the pose roll.
        extra["animations"]["extra2"]["timeline"] = {
            "0.7": ["v.maid_fixture_pose ? { v.roaming.fixture_state = 17; v.fixture_number = 23; };"],
            "0.5": ["v.maid_fixture_pose && !v.maid_fixture_sync_sent ? { "
                    "v.maid_fixture_sync_sent = 1; ysm.sync(41); };"],
        }
        extra_path.write_text(json.dumps(extra))
        (folder / "functions").mkdir()
        (folder / "functions/fixture_receive@sync.molang").write_text(
            "v.maid_fixture_sync_angle = args[0];", encoding="utf-8")
        motions = {motion: {"loop": True, "animation_length": 1.0,
                            "bones": {"replay_probe": {"rotation": {"0.0": [0, 0, low],
                                                                   "0.5": [0, 0, high], "1.0": [0, 0, low]}}}}
                   for motion, low, high in (("idle", 12, 36), ("walk", 48, 72), ("run", 75, 89), ("sit", 92, 109))}
        if name == "maid-a":
            motions["jump"] = {"loop": True, "animation_length": 1.0,
                               "bones": {"replay_probe": {"rotation": [0, 0, 145]}}}
        motions["sit"]["bones"]["foot_probe"] = {"position": [0, 6 if name == "maid-a" else -6, 0]}
        if name == "maid-a":
            # Lift the rotating test cube clear of the contact probe through the full loop.
            motions["sit"]["bones"]["replay_probe"]["position"] = [0, 8, 0]
        motions["sit"]["bones"][support] = {"position": [0, 2, 0]}
        for clip in motions.values():
            clip["bones"]["jump_probe"] = {"position": ["q.is_jumping + 2 * ctrl.jump", 0, 0]}
        probes = {"health_probe": "q.health", "roaming_probe": "v.roaming.fixture_state",
                  "number_probe": "v.fixture_number", "string_probe": "v.fixture_radio == 'cobalt' ? 1 : (v.fixture_radio == 'ochre' ? 2 : 0)"}
        for clip in (*motions.values(), *extra["animations"].values()):
            for bone, expr in probes.items():
                clip["bones"][bone] = {"position": [expr, 0, 0]}
        extra_path.write_text(json.dumps(extra))
        for clip, offset in (("maid_child", 2), ("fallback_child", 3), ("dotted_root", 4), ("shadowed", 5)):
            motions[clip] = {"loop": True, "animation_length": 1, "bones": {clip + "_probe": {"position": [offset, 0, 0]}}}

        def seated(entry):
            return {"initial_state": "idle", "states": {
                "idle": {"transitions": [{entry: "tlm.is_sitting"}]},
                entry: {"transitions": [{"idle": "!tlm.is_sitting"}]}}}

        def looping(clip):
            return {"initial_state": "play", "states": {"play": {"animations": [clip]}}}
        (folder / "slots.controller.json").write_text(json.dumps({"format_version": "1.10.0", "animation_controllers": {
            "maid.post_main_fixture": seated("ysm-entry-seat"),
            "maid.post_main_fixture.seat": looping("maid_child"),
            "player.post_main_fixture": looping("shadowed"),
            "player.parallel_fixture": seated("ysm-entry-seat.deep"),
            "player.parallel_fixture.seat.deep": looping("fallback_child"),
            "maid.post_main_fixture.independent": looping("dotted_root"),
        }}))
        (folder / "main.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": motions}))
        (folder / "arrow.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
            "arrow_pose": {"loop": True, "animation_length": 1, "bones": {
                "roaming_probe": {"scale": "v.roaming.fixture_cutover ?? 0.5"}}}}}))
        (folder / "arrow.controller.json").write_text(json.dumps({"format_version": "1.10.0", "animation_controllers": {
            "projectile.pre_main": {"initial_state": "idle", "states": {"idle": {"animations": ["arrow_pose"]}}}}}))
        (folder / "ysm.json").write_text(json.dumps({
            "metadata": {"name": name},
            "properties": {"default_texture": "surface", "width_scale": 1, "height_scale": 1,
                           "extra_animation": {"extra2": "#fixture_pose", "extra1": "Held turn"},
                           "extra_animation_buttons": [{"id": "fixture_pose", "name": "Looping turn",
                               "config_forms": [{"type": "checkbox", "title": "Shift the authored pose",
                                                 "value": "v.maid_fixture_pose"},
                                                 {"type": "radio", "title": "Palette",
                                                  "value": "v.fixture_radio == 'cobalt' ? 1 : 0",
                                                  "labels": {"Ochre": "v.fixture_radio = 'ochre';",
                                                             "Cobalt": "v.fixture_radio = 'cobalt';"}}]}]},
            "files": {"player": {"model": {"main": "main.json", "arm": "arm.json"},
                                 "texture": ["surface.png", "accent.png"],
                                 "animation_controllers": ["slots.controller.json"],
                                 "animation": {"main": "main.animation.json", "extra": "extra.animation.json"}},
                      "projectiles": {"minecraft:arrow": {"model": "main.json", "texture": "accent.png",
                                                           "animation": "arrow.animation.json", "controller": "arrow.controller.json"}}},
        }))


def run_maid(args, work, signals, watch, reboot, restart, join_late_viewer, marker, wait_for):
    owner, observer = PUBLISHER, VIEWERS[0]

    def note(message):
        with (work / "scenario.txt").open("a", encoding="utf-8") as report:
            report.write(message + "\n")
        print(message, flush=True)

    def wait(description, predicate, timeout=None):
        try:
            wait_for(description, predicate, watch, args.timeout if timeout is None else timeout)
        except RuntimeError:
            for role in (owner, observer):
                note(f"Timed out or exited during {description}: {role} state {state(role)}")
            raise

    def state(role):
        report = signals / f"state-{role}"
        return dict(line.split("=", 1) for line in report.read_text().splitlines()) if report.is_file() else {}

    def get(role, key):
        return state(role).get(key, "")

    def client(role, action):
        marker(signals, f"action-{role}", action)
        response = signals / f"applied-{role}"
        wait(f"{role}: {action}", lambda: response.is_file() and response.read_text() == action)

    def open_maid(index, stage):
        client(owner, f"open {index} {stage}")
        client(owner, f"picker {index} {stage}")

    def close_maid(index, stage, *, tracked=True):
        client(owner, f"picker-back {'native' if tracked else 'world'} {stage}")
        if tracked:
            client(owner, f"close-native {index} {stage}")
        wait(f"world after {stage}", lambda: get(owner, "screen") == "world")

    def mode(value, stage):
        client(owner, f"mode {value.lower()} {stage}")
        wait(f"selected maid mode {value} ({stage})", lambda: get(owner, "selectedMode") == value)

    def card(name, stage):
        client(owner, f"card {name} {stage}")

    def textures(model, texture, stage):
        client(owner, f"textures {model} {texture} {stage}")

    def choose_texture(texture, stage):
        client(owner, f"texture {texture} {stage}")
        wait(f"texture grid acknowledges {texture} ({stage})", lambda: get(owner, "selectedTexture") == texture)
        client(owner, f"texture-back {stage}")

    def screenshot(role, name):
        client(role, f"screenshot {name}")
        wait(f"screenshot {name}", (signals / f"maid-{name}.png").is_file)

    def transfer(role):
        return tuple(int(get(role, key)) for key in ("offers", "up", "pulls", "down"))

    def bodies():
        return list((work / "server").glob("**/openysm_showcase_server/saved-looks/*.look"))

    def model_work(role):
        return (int(get(role, "packs")), *transfer(role))

    def both_mode(value, index=0):
        return all(get(role, f"mode{index}") == value for role in (owner, observer))

    def stays_original(role, index):
        return get(role, f"draw{index}") == original[role][index] and not get(role, f"model{index}")

    wait("current peers negotiate initial Vanilla maids and Local players", lambda: all(
        get(role, "policy") == "true" and get(role, "operator") == "false"
        and get(role, "protocolGeneration") == PUBLIC_GENERATION and get(role, "defaultMaidMode") == "VANILLA"
        and get(role, "defaultMode") == "LOCAL" and get(role, "persistActions") == "false" for role in (owner, observer)))
    config = work / "server/config/openysm_showcase_server-server.toml"
    initial_config = tomllib.loads(config.read_text())["showcase"]
    require(initial_config["DefaultMaidAppearanceMode"] == "VANILLA" and initial_config["DefaultAppearanceMode"] == "LOCAL"
            and initial_config["DefaultBotAppearanceMode"] == "PUBLIC" and initial_config["PersistAnimationState"] is False,
            f"Dedicated config did not start with Vanilla maids and Local players: {initial_config}")

    def server(action):
        marker(signals, "server-action", action)
        response = signals / "server-applied"
        wait(action, lambda: response.is_file() and response.read_text() == action)

    try:
        server("maid-stage")
        wait("both clients are on the staging platform", lambda: all(
            get(role, "onStage") == "true" for role in (owner, observer)))
        client(owner, "maid-creative-item")
        slot = signals / "maid-creative-slot"
        def creative_item_synced():
            server("maid-creative-check " + str(time.monotonic_ns()))
            return slot.is_file() and slot.read_text() == "touhou_little_maid:smart_slab_empty=1"
        wait("the dedicated server accepts the real Liequan item in hotbar slot 0", creative_item_synced)
        client(owner, "maid-creative-confirm")
        note("Creative hotbar update accepted touhou_little_maid:smart_slab_empty on the dedicated server; client remained in PLAY.")
        if args.maid_item_smoke:
            for role in (owner, observer):
                expected = ("libjf" if role == owner else "control") if args.maid_libjf else "any"
                client(role, f"maid-display {expected}")
                note(f"{role} ({expected}): statue, garage kit and normal maid passed fresh and cached extraction.")
            return
        server("maid-spawn")
        wait("both ordinary clients track and render the two nearby native maids", lambda: all(
            get(role, "policy") == "true" and all(get(role, f"inRange{i}") == "true"
            and get(role, f"draw{i}").startswith("native:") for i in (0, 1)) for role in (owner, observer)))
    except RuntimeError:
        server("maid-diagnose")
        note((signals / "maid-diagnostics").read_text().strip())
        for role in (owner, observer):
            note(f"{role} stage state: {state(role)}")
        raise
    wait("the owner's two maids are editable and the ordinary observer cannot edit either", lambda: all(
        get(owner, f"owned{i}") == get(owner, f"edit{i}") == "true"
        and get(observer, f"owned{i}") == get(observer, f"edit{i}") == "false" for i in (0, 1)))
    if args.maid_model:
        # Use the supplied archive through the actual owner model picker, then the ordinary public transfer path.
        peers = (owner, observer)
        server("maid-refocus reported-model")
        open_maid(0, "public-default")
        mode("PUBLIC", "public-default")
        close_maid(0, "public-default")
        wait("both peers render the public default without uploading", lambda: all(
            get(role, "draw0").startswith("default:") and not get(role, "sha0") for role in peers))
        open_maid(0, "public-default-texture")
        textures("default", get(owner, "texture0"), "public-default-texture")
        choose_texture("blue", "public-default-texture")
        close_maid(0, "public-default-texture")
        wait("both peers draw the first public default texture edit", lambda:
             all(get(role, "draw0") == "default:blue" for role in peers))
        for name, key in (("3_default_boy", "//openysm-builtin/misc/3_default_boy"), ("default", "default")):
            open_maid(0, "builtin-" + name)
            card(name, "builtin-" + name)
            close_maid(0, "builtin-" + name)
            wait(f"both peers draw shared id {key}", lambda: all(
                get(role, "draw0").startswith(key + ":") and not get(role, "sha0") for role in peers))
        require(all(model_work(role) == (0, 0, 0, 0, 0) for role in peers), "A builtin used the LOOK upload path")
        note("Public default, blue texture edit, built-in boy and default card rendered for owner and observer without a LOOK transfer.")
        open_maid(0, "reported-model-local")
        mode("LOCAL", "reported-model-local")
        card("reported-maid.ysm", "reported-model-local")
        wait("the supplied .ysm is applied in Local", lambda: get(owner, "model0").endswith("reported-maid.ysm"))
        close_maid(0, "reported-model-local")

        def sample_body(roles, sitting, stage, expected):
            before = {role: int(get(role, "draws0") or 0) for role in roles}
            wait(stage, lambda: all(get(role, "draw0").startswith(expected[role])
                                    and get(role, "sitting0") == str(sitting).lower()
                                    and int(get(role, "draws0") or 0) >= before[role] + 12 for role in roles))
            report = {role: {key: get(role, key + "0") for key in (
                "draw", "clip", "rootOffset", "headWorldY", "finiteVertices", "invalidVertices", "bodyMinY", "bodyMaxY")} for role in roles}
            note(f"Reported maid {stage}: {report}")
            for pose in report.values():
                require(int(pose["finiteVertices"]) > 0 and int(pose["invalidVertices"]) == 0,
                        f"Invalid posed model body during {stage}: {pose}")
            if args.evidence_dir:
                screenshot(roles[-1], "reported-" + stage.replace(" ", "-"))
            return report

        private = {owner: "\x00local:reported-maid.ysm:"}
        standing = sample_body((owner,), False, "local-standing", private)
        server("maid-sit")
        seated = sample_body((owner,), True, "local-sitting", private)
        server("maid-stand")
        sample_body((owner,), False, "local-standing-return", private)
        # Check head and root positions in addition to successful render submission. The body can be submitted offscreen.
        def reasonable(report, previous):
            for role, pose in report.items():
                old = previous[role]
                head, old_head = float(pose["headWorldY"]), float(old["headWorldY"])
                require(math.isfinite(head) and math.isfinite(old_head) and abs(head - old_head) < 4
                        and abs(float(pose["rootOffset"])) < 4, f"Sitting displaced the supplied maid outside her body: {pose}")

        reasonable(seated, standing)
        downloads = get(owner, "pulls"), get(owner, "down")
        open_maid(0, "reported-model-public")
        mode("PUBLIC", "reported-model-public")
        card("reported-maid.ysm", "reported-model-public")
        client(owner, "confirm reported-model-public")
        close_maid(0, "reported-model-public")
        wait("both peers receive the supplied maid LOOK", lambda: all(get(role, "mode0") == "PUBLIC"
             and len(get(role, "sha0")) == 64 and get(role, "draw0").startswith("showcase:") for role in peers))
        digest = get(owner, "sha0")
        public = {role: "showcase:" + digest + ":" for role in peers}
        standing = sample_body(peers, False, "public-standing", public)
        require(downloads == (get(owner, "pulls"), get(owner, "down")), "Owner re-downloaded its own approved model")
        server("maid-sit")
        seated = sample_body(peers, True, "public-sitting", public)
        reasonable(seated, standing)
        server("maid-stand")
        sample_body(peers, False, "public-standing-return", public)
        note("The supplied model stayed at the maid with finite submitted geometry through local and public sitting and standing.")
        before = state(observer)
        server("maid-warm-distance")
        wait("observer is over 64 blocks away but the maid remains paired", lambda:
             float(get(observer, "playerPos").strip("()").split(",")[2]) < -59
             and get(observer, "tracked") == "true,true" and get(observer, "instance0") == before["instance0"])
        wait("settle the distant observer camera", lambda: int(get(observer, "gameTime")) > int(before["gameTime"]) + 10)
        away = state(observer)
        wait("warm maid stays beyond 64 blocks for 145 ticks", lambda:
             int(get(observer, "gameTime")) >= int(away["gameTime"]) + 145)
        held = state(observer)
        require(held["tracked"] == "true,true" and held["instance0"] == before["instance0"]
                and held["draws0"] == away["draws0"] and held["readyAssembly0"] == before["readyAssembly0"] != "0",
                f"Offscreen maid lost its ready model: before={before['readyAssembly0']}, after={held.get('readyAssembly0')}")
        server("maid-refocus reported-warm-return")
        wait("observer immediately resumes the supplied warm look", lambda: get(observer, "draw0").startswith(public[observer])
             and int(get(observer, "draws0")) >= int(held["draws0"]) + 20)
        returned = state(observer)
        require(returned["nativeFrames0"] == before["nativeFrames0"] and returned["readyAssembly0"] == before["readyAssembly0"]
                and returned["pulls"] == before["pulls"] and returned["down"] == before["down"],
                "Offscreen maid reloaded or submitted its native body on return")
        note("The supplied public maid kept the exact decoded body beyond 64 blocks while tracked, with 145 offscreen ticks, zero additional pulls and zero native frames on return.")
        return
    client(owner, "player-preferences layout")
    original = {role: tuple(get(role, f"draw{i}") for i in (0, 1)) for role in (owner, observer)}
    require(get(owner, "uuid0") != get(owner, "uuid1"), "Fixture reported the same maid twice")
    note(f"Two actual Liequan maids {get(owner, 'uuid0')} and {get(owner, 'uuid1')} rendered their original bodies.")
    client(owner, "open 0 native-sound")
    # The next action waits for the genuine server-opened container and verifies both widgets before clicking Sound.
    if args.evidence_dir:
        screenshot(owner, "native-panel")
    client(owner, "sound 0 native-sound")
    client(owner, "open 0 native-picker")
    client(owner, "picker 0 native-picker")
    client(owner, "picker-back native native-return")
    client(owner, "picker 0 after-return")
    note("The original Sound button at (52,14) opened Liequan's sound-pack screen. The new adjacent (42,14) icon opened the real maid picker, and Back reopened the same maid container.")

    wait("Vanilla mode is selected on the untouched maid picker", lambda:
         get(owner, "selectedMode") == "VANILLA" and get(owner, "textureButton") == "false")
    card("maid-b", "vanilla-retention")
    wait("Vanilla model card retains a private choice and leaves the native look selected", lambda:
         get(owner, "selectedMode") == "VANILLA"
         and get(owner, "textureButton") == "false")
    close_maid(0, "vanilla-retention")
    wait("both peers submit fresh frames of the original Vanilla maid", lambda:
         all(stays_original(role, 0) for role in (owner, observer)))
    require(model_work(owner) == model_work(observer) == (0, 0, 0, 0, 0),
            "Vanilla card selection prepared or sent a model body")
    open_maid(0, "retained-local")
    mode("LOCAL", "retained-local")
    close_maid(0, "retained-local")
    wait("switching to Local reveals the privately retained model", lambda:
         get(owner, "draw0").endswith("maid-b:surface") and get(owner, "draw1") == original[owner][1])
    open_maid(0, "local-card")
    card("maid-a.ysm", "local-card")
    wait("one Local card press immediately applies the selected model in the picker", lambda:
         get(owner, "model0").endswith("maid-a.ysm") and get(owner, "texture0") == "surface"
         and get(owner, "screen") == "MaidModelScreen")
    close_maid(0, "local-hover")
    server("maid-sit hovering-fixture")
    wait("the raised authored foot is lowered to the floor while seated", lambda:
         get(owner, "draw0").endswith("maid-a.ysm:surface") and get(owner, "sitting0") == "true"
         and abs(float(get(owner, "footLift0") or "nan") - 6) < 0.05
         and abs(float(get(owner, "footWorldY0") or "nan")) < 0.025)
    note("The floor solver lowered the seated SeatLocator fixture's elevated foot to floor height.")
    server("maid-stand hovering-fixture")
    open_maid(0, "local-gait")
    card("maid-b", "local-gait")
    wait("the second Local card press directly restores the gait fixture", lambda:
         get(owner, "model0").endswith("maid-b") and get(owner, "texture0") == "surface")
    close_maid(0, "local-gait")
    wait("only the selected maid submits the directly selected local model", lambda:
         get(owner, "draw0").endswith("maid-b:surface") and get(owner, "draw1") == original[owner][1])
    require(tuple(get(observer, f"draw{i}") for i in (0, 1)) == original[observer]
            and model_work(owner) == model_work(observer) == (0, 0, 0, 0, 0),
            "Local card selection leaked a model or prepared a transfer")
    note("Generation 15 started in Vanilla for maids and Local for players. A Vanilla card retained the private look while both clients drew the native body. Switching to Local revealed it and further card presses changed it directly with zero packing or transfer.")

    def sample_roll(role, description, low, high, *, sitting=False, moving=False, covered=None):
        observation = []
        coverage = []
        samples = []
        last_frame = None
        began = time.monotonic()

        def changing():
            nonlocal last_frame
            report = state(role)
            if (report.get("draw0", "").endswith("maid-b:surface")
                    or report.get("draw0", "").startswith("showcase:")) and (
                    report.get("sitting0") == str(sitting).lower()
                    and report.get("draws0") != last_frame):
                last_frame = report.get("draws0")
                roll = abs(float(report["roll0"]))
                speed = float(report["walkSpeed0"])
                position = report["maidPos0"].strip("()").split(",")
                samples.append((roll, float(position[0]), float(position[2]), speed, report.get("clip0", "")))
                if low < roll < high and (not moving or speed > 0.025):
                    observation.append(roll)
                    if covered is not None:
                        coverage.append((float(report[covered]), float(report["footLift0"])))
            return len(observation) >= 3 and max(observation) - min(observation) >= 0.06

        try:
            wait(f"{role} submitted changing replay_probe rotation for {description} within {low}–{high} rad",
                 changing, min(args.timeout, 20))
        finally:
            if samples:
                active = [sample for sample in samples if sample[3] > 0.025]
                data = active if moving and active else samples
                rolls, xs, zs, speeds, clips = zip(*data)
                note(f"{role} {description}: sampled {len(data)}/{len(samples)} frames over "
                     f"{time.monotonic() - began:.2f}s; x={min(xs):.3f}–{max(xs):.3f}, z={min(zs):.3f}–{max(zs):.3f}, "
                     f"native speed={min(speeds):.3f}–{max(speeds):.3f}, roll={min(rolls):.3f}–{max(rolls):.3f} rad, "
                     f"clips={sorted(set(clips))}.")
            else:
                note(f"{role} {description}: no matching submitted frames over {time.monotonic() - began:.2f}s.")
        return coverage

    def check_slots(role, stage, seated):
        keys = ("maid_child_probe0", "fallback_child_probe0", "dotted_root_probe0", "shadowed_probe0")
        expected = (2, 3, 4, 0) if seated else (0, 0, 4, 0)
        def matches():
            report = state(role)
            return report.get("sitting0") == str(seated).lower() and all(
                abs(abs(float(report.get(key, "nan"))) - value) < 0.05 for key, value in zip(keys, expected))
        try:
            wait(f"{role} maid slots {stage} match {expected}", matches, 8)
        finally:
            report = state(role)
            note(f"{role} {stage} sitting={report.get('sitting0')} maid/fallback/dotted/shadowed: "
                 f"{tuple(report.get(key) for key in keys)}")

    def check_jump(pace, roles, expected):
        observed = {}

        def airborne():
            for role in roles:
                report = state(role)
                _, y, z = map(float, report["maidPos0"].strip("()").split(","))
                roll = abs(float(report["roll0"]))
                pose = abs(roll - 2.53) < 0.05 if expected == "jump" else 0.16 < roll < 0.72
                if (y > 81.4 and (pace == "jump" or z > 8.6) and pose
                        and report.get("clip0", "").endswith(f"-> {expected}")
                        and abs(abs(float(report.get("jump_probe0", "nan"))) - 3) < 0.05):
                    observed[role] = (round(y, 3), round(z, 3), round(roll, 3))
            return len(observed) == len(roles)

        def grounded(role):
            report = state(role)
            return (report.get("clip0", "").endswith("-> idle") and abs(float(report.get("jump_probe0", "nan"))) < 0.05
                    and abs(float(report["maidPos0"].strip("()").split(",")[1]) - 81) < 0.01)

        wait("flat idle before takeoff", lambda: all(grounded(role) for role in roles))
        server(f"maid-pace {pace}")
        wait(f"{pace} selects {expected}, authored bone roll and both jump queries", airborne, 5)
        done = signals / "maid-paced"
        wait("landing and settled idle", lambda: done.is_file() and done.read_text() == pace
             and all(grounded(role) for role in roles))
        note(f"{pace}: airborne {expected}, q.is_jumping + ctrl.jump, then idle; (y,z,roll)={observed}")

    idle_y = sample_roll(owner, "idle", 0.16, 0.72, covered="footWorldY0")
    # Local maid-b has neither a jump clip nor the default rig's bones.
    check_jump("jump", (owner,), "idle")
    check_slots(owner, "LOCAL idle", False)
    server("maid-sit")
    sit_y = sample_roll(owner, "seated on the floor", 1.57, 1.94, sitting=True, covered="footWorldY0")
    check_slots(owner, "LOCAL seated", True)
    require(all(abs(y - 0.135) < 0.04 for y, _ in idle_y)
            and all(abs(y) < 0.04 and abs(lift + 6.0) < 0.05 for y, lift in sit_y),
            f"Expected standing to preserve authored offset and seated feet to meet the floor: standing={idle_y}, seated={sit_y}")
    note(f"Standing retains the authored offset {idle_y}. The floor solver raised the seated hips fixture's low foot to floor height {sit_y}.")
    server("maid-stand")
    sample_roll(owner, "standing again", 0.16, 0.72)
    check_slots(owner, "LOCAL standing again", False)

    def paced(gait, stage, role=owner, low=None, high=None):
        server(f"maid-pace {gait} {stage.replace(' ', '-')}")
        if low is not None:
            sample_roll(role, stage, low, high, moving=True)
        wait(f"pacing complete ({stage})", lambda: (signals / "maid-paced").is_file()
             and (signals / "maid-paced").read_text() == f"{gait} {stage.replace(' ', '-')}")
        def settled_at_mark():
            position = get(owner, "maidPos0").strip("()").split(",")
            return len(position) == 3 and abs(float(position[0]) - 7.05) < 0.08 \
                and abs(float(position[2]) - 8.5) < 0.08 and float(get(owner, "walkSpeed0") or 1) < 0.05

        wait(f"maid returned to mark with settled gait ({stage})", settled_at_mark)

    paced("walk", "main walk", low=0.81, high=1.27)
    paced("fast", "main run", low=1.30, high=1.57)
    initial = {role: state(role) for role in (owner, observer)}
    require(initial[owner]["cubes0"] == "3", "Local maid-b did not submit its authored geometry and foot probe")

    def same_level_and_players():
        return all(get(role, "level") == initial[role]["level"] and get(role, "onStage") == "true"
                   for role in (owner, observer))

    open_maid(0, "distance")
    server("maid-distance")
    wait("target stays tracked beyond five blocks in the same level", lambda: same_level_and_players()
         and all(get(role, "tracked") == "true,true" and get(role, "inRange0") == "false" for role in (owner, observer)))
    textures("maid-b", "surface", "distance")
    choose_texture("accent", "distance")
    wait("the left texture click applies while the maid is still tracked beyond five blocks", lambda:
         get(owner, "texture0") == "accent" and get(owner, "inRange0") == "false")

    server("maid-untrack")
    wait("target vanishes from both trackers while the server keeps it loaded in the same level", lambda:
         same_level_and_players() and all(get(role, "tracked") == "false,true" for role in (owner, observer)))
    client(owner, "window 640 360 compact-off-tracked")
    wait("replay switches to a compact GUI", lambda: 0 < int(get(owner, "width") or 0) <= 640
         and 0 < int(get(owner, "height") or 0) <= 360)
    textures("maid-b", "accent", "untracked-local")
    choose_texture("surface", "untracked-local")
    require(model_work(owner) == model_work(observer) == (0, 0, 0, 0, 0),
            "Distant or off-tracked Local texture selection prepared or sent model bytes")
    mode("PUBLIC", "untracked")
    card("maid-a.ysm", "off-tracked-veto")
    wait("new Public local card opens consent without preparing publication", lambda: get(owner, "screen") == "ConfirmScreen")
    require(model_work(owner) == (0, 0, 0, 0, 0), "The Public consent prompt initiated publication before confirmation")
    if args.evidence_dir:
        screenshot(owner, "off-tracked-consent")
    client(owner, "cancel off-tracked-veto")
    require(model_work(owner) == (0, 0, 0, 0, 0), "Vetoing Public consent prepared or sent model bytes")
    card("maid-a.ysm", "off-tracked-confirm")
    client(owner, "confirm off-tracked-confirm")
    wait("server confirms upload for the same bound UUID with no tracked client entity", lambda:
         get(owner, "result").endswith(":true:published") and get(owner, "tracked") == "false,true")
    close_maid(0, "off-tracked-confirm", tracked=False)
    client(owner, "window 854 480 restore-size")
    server("maid-return")
    wait("same UUID returns as a fresh tracked instance with exact shared geometry", lambda:
         same_level_and_players()
         and all(get(role, "tracked") == "true,true" and get(role, "uuid0") == initial[role]["uuid0"]
                 and get(role, "instance0") != initial[role]["instance0"]
                 and get(role, "instance1") == initial[role]["instance1"] for role in (owner, observer))
         and all(get(role, "draw0").startswith("showcase:") and get(role, "draw0").endswith(":surface")
                 and get(role, "cubes0") == "4" and get(role, "draw1") == original[role][1] for role in (owner, observer)))
    first_draw = get(observer, "draw0")
    digest = first_draw.split(":")[1]
    wait("both clients draw the exact published body", lambda: get(owner, "draw0") == first_draw)
    for seated in (False, True, False):
        server("maid-sit slots" if seated else "maid-stand slots")
        for role in (owner, observer):
            check_slots(role, "PUBLIC seated" if seated else "PUBLIC standing", seated)
    check_jump("jump", (owner, observer), "jump")
    check_jump("jump-forward", (owner, observer), "jump")
    first = transfer(owner)
    cold = transfer(observer)
    require(len(digest) == 64 and first[0] == 1 and first[1] > 0 and cold[2:] == (1, first[1]),
            f"Expected one confirmed upload and one cold observer pull, got {first} and {cold}")
    wait("dedicated server stores one exact shared body file", lambda: len(bodies()) == 1)
    blob, = bodies()
    packed = blob.read_bytes()
    original_source = work / owner / "config/openysm_showcase_client/models/custom/maid-a.ysm"
    look_header = "59534d4c00000005"
    require(hashlib.sha256(packed).hexdigest() == digest and packed[:8].hex() == look_header
            and packed != original_source.read_bytes() and all(get(role, key) == look_header for role, key in
                ((owner, "maidUploadHeader"), (observer, "lookPullHeader"))),
            "Maid upload/pull and persisted bytes must use LOOK v5 instead of the imported archive")
    note(f"The real .ysm input was {original_source.stat().st_size} bytes. Upload, disk and received body carried the LOOK v5 header and {len(packed)} bytes.")
    owner_config = work / owner / "config/openysm_showcase_client"
    preference_dirs = ("server-appearances", "maid-appearances")
    for name in preference_dirs:
        records = list((owner_config / "preferences" / name).glob("*.json"))
        require(len(records) == 1 and len(records[0].stem) == 64 and all(c in "0123456789abcdef" for c in records[0].stem),
                f"Expected one hashed preference in {name}: {records}")
    require(all((owner_config / path).is_file() for path in ("preferences/selection.json", "keys/local-picker/key"))
            and (work / observer / "config/openysm_showcase_client/keys/showcase-cache.key").is_file()
            and (work / "server/config/openysm_showcase_server/keys/server_index").is_file()
            and all(not (work / role / "config/openysm_showcase_client/cache/server").exists() for role in (owner, observer)),
            "Role-specific preferences, keys or dedicated cache ownership do not match the new layout")
    legacy = work / owner / "config/openysm_showcase"
    require(len((owner_config / "keys/local-picker/key").read_bytes()) == 56
            and not (owner_config / "cache/local-picker/key").exists()
            and (legacy / "cache/local-picker/key").read_bytes() == bytes(range(56))
            and json.loads((legacy / "client_selection.json").read_text()) == {"model_id": "default", "texture_id": "default"}
            and (legacy / "legacy-model-note.txt").read_bytes() == b"fixture user file\n",
            "Legacy user settings or key were modified or automatically migrated")
    note("Legacy picker key/settings and unrelated user data stayed in the old root; new client keys, selection, appearance cache and server catalog were written to separate roots.")
    note(f"Public confirmation while untracked fetched one {first[1]}-byte body after return. Both clients rendered UUID {get(owner, 'uuid0')} with digest {digest} and independent native neighbor.")

    peers = (owner, observer)
    maid_uuids = tuple(get(owner, f"uuid{i}") for i in (0, 1))
    saved_path = blob.with_name(f"maid-{maid_uuids[0]}.json")
    original_blob = blob.stat()
    saved_surface = json.loads(saved_path.read_text())
    require(saved_surface["blob"] == blob.stem and saved_surface["body"]["sha256"] == digest
            and saved_surface["texture"] == "surface", f"Unexpected first saved maid record: {saved_surface}")
    require(model_work(owner)[0] == 1 and model_work(observer)[0] == 0,
            "The consent path did not observe exactly one packing call")

    def saved_texture(texture):
        saved = json.loads(saved_path.read_text())
        current_blob = blob.stat()
        require(saved == dict(saved_surface, texture=texture)
                and (current_blob.st_dev, current_blob.st_ino, current_blob.st_mtime_ns, current_blob.st_size)
                == (original_blob.st_dev, original_blob.st_ino, original_blob.st_mtime_ns, original_blob.st_size)
                and hashlib.sha256(blob.read_bytes()).hexdigest() == digest and bodies() == [blob],
                f"The texture edit or restart replaced the saved body or changed other maid metadata: {saved}")

    def live_appearance(report):
        return tuple(report[key] for key in ("uuid0", "mode0", "revision0", "wireModel0", "sha0", "packed0", "unpacked0",
                                            "playRevision0", "action0", "start0", "end0", "locked0"))

    def public_texture(texture, stage, *, compact_evidence=False):
        before = {role: state(role) for role in peers}
        work_before = {role: model_work(role) for role in peers}
        previous_texture = before[owner]["wireTexture0"]
        open_maid(0, stage)
        wait(f"the left button is ready for the exact current Public appearance ({stage})", lambda:
             get(owner, "selectedMode") == "PUBLIC" and get(owner, "textureButton") == "true")
        if compact_evidence and args.evidence_dir:
            screenshot(owner, "direct-public-picker-640x480")
        textures(f"showcase:{digest}", previous_texture, stage)
        if compact_evidence and args.evidence_dir:
            screenshot(owner, "current-public-textures-640x480")
        choose_texture(texture, stage)
        close_maid(0, stage)
        expected = f"showcase:{digest}:{texture}"
        wait(f"both peers receive and draw {texture} on the exact approved body ({stage})", lambda: all(
             get(role, "draw0") == expected and get(role, "wireTexture0") == texture
             and int(get(role, "appearancePackets0")) > int(before[role]["appearancePackets0"])
             and int(get(role, "draws0")) > int(before[role]["draws0"]) for role in peers))
        require(all(live_appearance(state(role)) == live_appearance(before[role])
                    and model_work(role) == work_before[role] for role in peers),
                f"Texture {texture} changed the approved revision or playback, or did additional body work ({stage})")
        saved_texture(texture)
        note(f"{stage}: both peers drew {texture} on digest {digest} at the same revision "
             f"{before[owner]['revision0']}, with unchanged blob {blob.name}, playback and pack/offer/upload/pull counters.")
        return expected

    old_public_revision = get(owner, "revision0")
    client(owner, "window 640 480 compact-public-textures")
    wait("640×480 replay viewport is active", lambda:
         int(get(owner, "width") or 0) == 640 and int(get(owner, "height") or 0) == 480)
    first_draw = public_texture("accent", "public-texture-saved", compact_evidence=True)
    client(owner, "window 854 480 normal-after-textures")

    def rejected_texture(role, command, result):
        before = {peer: state(peer) for peer in peers}
        before_work = {peer: model_work(peer) for peer in peers}
        record = saved_path.read_bytes()
        client(role, command)
        wait(f"{role} receives texture rejection {result}", lambda: get(role, "result") == result)
        require(all(get(peer, "draw0") == first_draw and get(peer, "wireTexture0") == "accent"
                    and get(peer, "appearancePackets0") == before[peer]["appearancePackets0"]
                    and live_appearance(state(peer)) == live_appearance(before[peer])
                    and model_work(peer) == before_work[peer] for peer in peers)
                and saved_path.read_bytes() == record, f"Rejected texture changed appearance or saved data: {command}")
        saved_texture("accent")

    client(observer, "deny-mode 0 ordinary")
    wait("server denies a well-formed non-owner mode change", lambda: get(observer, "result") == "-90001:false:denied")
    require(get(owner, "draw0") == get(observer, "draw0") == first_draw, "Denied mode change affected Public appearance")
    rejected_texture(observer, "deny-texture 0 surface", "-90002:false:denied")

    open_maid(0, "private-over-public")
    mode("LOCAL", "private-over-public")
    close_maid(0, "private-over-public")
    wait("Local suppresses the shared body and reveals only the private off-tracked texture choice", lambda:
         both_mode("LOCAL") and get(owner, "draw0").endswith("maid-b:surface") and stays_original(observer, 0))
    open_maid(0, "vanilla")
    mode("VANILLA", "vanilla")
    close_maid(0, "vanilla")
    wait("Vanilla submits the original body on both clients", lambda:
         both_mode("VANILLA") and all(stays_original(role, 0) for role in peers))
    open_maid(0, "retained-public")
    mode("PUBLIC", "retained-public")
    close_maid(0, "retained-public")
    wait("the retained Public look returns at a new revision without another offer", lambda:
         both_mode("PUBLIC") and all(get(role, "draw0") == first_draw and get(role, "revision0") != old_public_revision
                                     for role in peers))
    require(transfer(owner) == first and transfer(observer) == cold, "Mode replay retransferred a retained body")
    saved_texture("accent")
    note("The exact published body and edited texture survived Local and Vanilla. Only the owner's targeted maid rendered the retained private model under Local.")

    persistence = False

    def maid_default(mode):
        wait(f"both clients receive maid default {mode} and player default LOCAL", lambda: all(
             get(role, "defaultMaidMode") == mode and get(role, "defaultMode") == "LOCAL" for role in peers))
        actual = tomllib.loads(config.read_text())["showcase"]
        require(actual == dict(initial_config, DefaultMaidAppearanceMode=mode, PersistAnimationState=persistence), f"Unexpected OP settings save: {actual}")

    def save_default(mode, stage):
        client(observer, f"admin-home {stage}")
        client(observer, f"admin-open-limits {stage}")
        client(observer, f"admin-default {mode} {stage}")
        maid_default(mode)
        client(observer, f"world {stage}")
        open_maid(1, stage)
        wait(f"untouched maid's selected mode follows {mode}", lambda: get(owner, "selectedMode") == mode)
        close_maid(1, stage)
        open_maid(0, f"explicit-{stage}")
        wait("explicit Public mode in the real picker overrides the negotiated default", lambda:
             get(owner, "selectedMode") == "PUBLIC" and get(owner, "textureButton") == "true")
        close_maid(0, f"explicit-{stage}")

    server("op-viewer-a")
    wait("only the promoted client receives management access", lambda: get(observer, "operator") == "true"
         and get(owner, "operator") == "false")
    save_default("PUBLIC", "default-public")
    wait("both peers draw the player default on the untouched maid", lambda:
         all(get(role, "draw1").startswith("default:") for role in peers))
    save_default("LOCAL", "default-local")
    before_inherited = {role: state(role) for role in peers}
    inherited_work = {role: model_work(role) for role in peers}
    open_maid(1, "inherited-local-card")
    wait("the second maid inherits Local before the card click", lambda: get(owner, "selectedMode") == "LOCAL")
    card("maid-b", "inherited-local-card")
    wait("the Local card applies the private model from the picker", lambda:
         get(owner, "model1").endswith("maid-b") and get(owner, "texture1") == "surface")
    close_maid(1, "inherited-local-card")
    wait("only the owner draws the private model under inherited Local", lambda:
         get(owner, "draw1").endswith("maid-b:surface") and stays_original(observer, 1)
         and all(int(get(role, "draws1")) > int(before_inherited[role]["draws1"]) for role in peers))
    require(all(get(role, "requests") == before_inherited[role]["requests"]
                and model_work(role) == inherited_work[role] for role in peers),
            "Applying a card under inherited Local sent a protocol request or did body work")
    save_default("VANILLA", "default-vanilla")
    wait("the second maid returns to native render when its inherited default returns to Vanilla", lambda:
         all(stays_original(role, 1) for role in peers))
    open_maid(1, "inherited-vanilla-retains-choice")
    wait("Vanilla remains selected without a texture action", lambda:
         get(owner, "selectedMode") == "VANILLA"
         and get(owner, "textureButton") == "false")
    close_maid(1, "inherited-vanilla-retains-choice")
    note("The second maid inherited Local and drew its selected private card without packing or sending a request. Restoring the Vanilla default brought back the native body without a clear action.")
    server("deop-viewer-a")
    wait("the promoted client returns to ordinary permissions", lambda: get(observer, "operator") == "false")
    # This real owner sends a deliberately high request ID, so reboot before the next picker request.
    rejected_texture(owner, f"stale-texture 0 surface {old_public_revision}", "-90002:false:stale")
    server("maid-save")
    signals, watch = reboot()
    maid_default("VANILLA")
    wait("fresh maid clients are ordinary again", lambda: all(
         get(role, "policy") == "true" and get(role, "protocolGeneration") == PUBLIC_GENERATION and get(role, "operator") == "false"
         for role in peers))
    server("maid-stage")
    wait("both restarted clients reach the saved platform", lambda: all(get(role, "onStage") == "true" for role in peers))
    server("maid-recover " + " ".join(maid_uuids))
    wait("the exact stored Public texture and untouched Vanilla maid recover with the same UUIDs", lambda:
         all(tuple(get(role, f"uuid{i}") for i in (0, 1)) == maid_uuids for role in peers)
         and both_mode("PUBLIC") and all(get(role, "draw0") == first_draw and get(role, "sha0") == digest
                                         and stays_original(role, 1) for role in peers))
    require(all(model_work(role)[:3] == (0, 0, 0) for role in peers), "Public restore repacked or reuploaded the saved model")
    saved_texture("accent")

    open_maid(0, "same-public-card-reboot")
    wait("restored Public picker can open its current texture", lambda:
         get(owner, "selectedMode") == "PUBLIC" and get(owner, "textureButton") == "true")
    repeat_before = {role: state(role) for role in peers}
    repeat_work = {role: model_work(role) for role in peers}
    client(owner, "current-card maid-a.ysm same-public-card-reboot")
    textures(f"showcase:{digest}", "accent", "same-public-card-reboot")
    client(owner, "texture-back same-public-card-reboot")
    close_maid(0, "same-public-card-reboot")
    wait("fresh frames preserve the approved body and texture after pressing the current Public card", lambda: all(
         get(role, "draw0") == first_draw and int(get(role, "draws0")) > int(repeat_before[role]["draws0"]) for role in peers))
    require(all(model_work(role) == repeat_work[role] and get(role, "requests") == repeat_before[role]["requests"]
                and live_appearance(state(role)) == live_appearance(repeat_before[role]) for role in peers)
            and get(observer, "appearancePackets0") == repeat_before[observer]["appearancePackets0"],
            "Clicking the unchanged Public card after reboot mutated or broadcast the approved appearance")
    saved_texture("accent")
    note("After dedicated and client JVM restart, clicking the same Public maid-a card opened no consent and sent no mutation request. Both peers kept the same maid UUID, revision, texture, digest, and blob with zero additional packing or transfer.")

    open_maid(1, "untouched-reboot")
    wait("untouched maid still shows selected Vanilla after restart", lambda: get(owner, "selectedMode") == "VANILLA")
    close_maid(1, "untouched-reboot")
    open_maid(0, "private-reboot")
    mode("LOCAL", "private-reboot")
    close_maid(0, "private-reboot")
    wait("private selection still survived the restart behind the explicit Public appearance", lambda:
         both_mode("LOCAL") and get(owner, "draw0").endswith("maid-b:surface") and stays_original(observer, 0))
    open_maid(0, "public-reboot")
    mode("PUBLIC", "public-reboot")
    close_maid(0, "public-reboot")
    wait("explicit Public again restores the exact pre-reboot digest and texture", lambda:
         both_mode("PUBLIC") and all(get(role, "draw0") == first_draw for role in peers))
    require(all(model_work(role)[:3] == (0, 0, 0) for role in peers), "Restoring the saved digest across reboot reuploaded the model")
    saved_texture("accent")
    note("OP changed the untouched maid default to Public, Local and back to Vanilla without altering the player default. A stale owner and non-owner texture request both left the saved appearance intact. The saved Public texture and original blob survived a dedicated reboot, alongside the independent retained private choice.")

    open_maid(1, "directory-direct")
    mode("PUBLIC", "directory-direct")
    before_directory = {role: model_work(role) for role in peers}
    card("3_default_boy", "directory-direct")
    wait("bundled directory card selects its Public model without consent", lambda:
         get(owner, "screen") == "MaidModelScreen" and all(
             get(role, "wireModel1").endswith("misc/3_default_boy") and not get(role, "sha1") for role in peers))
    close_maid(1, "directory-direct")
    require(all(model_work(role) == before_directory[role] for role in peers),
            "Selecting the directory model sent or prepared a Showcase body")

    open_maid(1, "second-share")
    card("maid-a.ysm", "second-share")
    client(owner, "confirm second-share")
    close_maid(1, "second-share")
    second_draw = f"showcase:{digest}:surface"
    wait("both clients submit the same body with independent textures for two maids", lambda: all(
         get(role, "draw0") == first_draw and get(role, "draw1") == second_draw for role in peers))
    require(bodies() == [blob] and model_work(owner)[:3] == (1, 1, first[1]),
            "The second maid failed to share the same exact saved body independently")

    def aim(role, index, stage):
        client(role, f"focus {stage}")
        client(role, f"aim {index} {stage}")
        client(role, f"sneak on {stage}")
        wait(f"{role} captured mouse, held Shift, and aimed at maid {index}", lambda:
             get(role, "focus") == get(role, "mouseGrabbed") == get(role, "sneak") == "true"
             and get(role, "hit") == maid_uuids[index])

    def open_wheel(stage):
        aim(owner, 0, stage)
        client(owner, f"roulette 1 {stage}")
        wait(f"modern maid wheel opened by real key ({stage})", lambda: get(owner, "screen") == "ModernAnimationRouletteScreen")

    server("maid-refocus")
    aim(observer, 0, "ordinary-hover")
    wait("a fresh observer renderer submission sees the crosshair target without an outline", lambda:
         get(observer, "outlineHit0") == maid_uuids[0] and get(observer, "outlineSneak0") == "true"
         and get(observer, "outline0") == get(observer, "outline1") == "false")
    client(observer, "roulette -1 ordinary-hover")
    client(observer, "sneak off ordinary-hover")

    aim(owner, 0, "owned-hover")
    wait("only the actual owner sees gold at renderer entry for exactly the crosshair maid", lambda:
         get(owner, "outline0") == "true" and get(owner, "outline1") == "false"
         and get(owner, "outlineHit0") == maid_uuids[0] and get(owner, "outlineSneak0") == "true"
         and get(observer, "outline0") == get(observer, "outline1") == "false")
    if args.evidence_dir:
        screenshot(owner, "target-outline")
    hovered_frames = int(get(owner, "outlineFrames0"))
    client(owner, "aim -1 clear-outline")
    wait("a fresh renderer entry clears the outline while the owner still holds Shift", lambda:
         int(get(owner, "outlineFrames0") or 0) > hovered_frames and get(owner, "outline0") == "false"
         and get(owner, "outlineHit0") not in maid_uuids and get(owner, "outlineSneak0") == "true")
    client(owner, "roulette-layout CLASSIC choose")
    aim(owner, 0, "classic-action")
    client(owner, "roulette 1 classic-action")
    wait("classic wheel opened for the same maid by the real key", lambda: get(owner, "screen") == "AnimationRouletteScreen")
    client(owner, "escape classic-action")
    client(owner, "roulette-layout MODERN choose")
    open_wheel("action")
    if args.evidence_dir:
        screenshot(owner, "modern-wheel")
    before = int(get(observer, "statePackets0") or 0)
    client(owner, "wheel action first")
    wait("observer receives the action, UUID and revision through MaidState", lambda: get(observer, "action0") == "extra2"
         and get(observer, "playRevision0") == get(observer, "revision0")
         and int(get(observer, "statePackets0") or 0) > before and get(observer, "action1") == "")
    sample_roll(observer, "Public wheel action", 2.08, 2.46)
    open_wheel("off-gear")
    client(owner, "wheel gear off-settings")
    config_count = int(get(owner, "configRequests"))
    client(owner, "settings-radio ochre")
    client(owner, "escape off-gear")
    client(owner, "sneak off off-gear")
    wait("persistence OFF relays the authored form and both peers render the applied radio", lambda:
         int(get(owner, "configRequests")) > config_count and bool(get(observer, "form0"))
         and all(get(role, "persistActions") == "false" and get(role, "draw0") == first_draw
                 and abs(abs(float(get(role, "string_probe0") or "nan")) - 2) < 0.05 for role in peers)
         and "fixture_radio=ochre" in get(observer, "values0")
         and "fixture_radio" not in get(observer, "values1"))
    server("maid-save off-config")
    motion_path = blob.with_name("motion.json")
    require(not motion_path.exists() or "fixture_radio" not in motion_path.read_text(),
            "The server saved the live radio value with persistence OFF")
    signals, watch = reboot()
    server("maid-stage off-config")
    server("maid-recover " + " ".join(maid_uuids))
    server("maid-refocus off-config")
    wait("dedicated reboot OFF restores the same bodies without the authored radio value", lambda: all(
         get(role, "persistActions") == "false" and get(role, "uuid0") == maid_uuids[0]
         and get(role, "draw0") == first_draw and get(role, "draw1") == second_draw
         and "fixture_radio" not in get(role, "values0")
         and abs(float(get(role, "string_probe0") or "nan")) < 0.05 for role in peers))
    note("With persistence OFF the real radio form reached the observer, whose world bone rendered ochre. A dedicated and client JVM reboot kept the appearance and reset the radio to its authored default.")
    config_count = int(get(owner, "configRequests"))
    server("op-viewer-a enable-persistence")
    wait("OP receives management rights again", lambda: get(observer, "operator") == "true")
    client(observer, "admin-home enable-persistence")
    client(observer, "admin-open-limits enable-persistence")
    client(observer, "admin-persist true enable-persistence")
    wait("actual OP widget enables persistence on both clients", lambda: all(get(role, "persistActions") == "true" for role in peers))
    persistence = True
    maid_default("VANILLA")
    client(observer, "world enable-persistence")
    server("deop-viewer-a enable-persistence")
    wait("OP demotion before playback tests", lambda: get(observer, "operator") == "false")
    client(owner, "roulette-layout MODERN after-off-reboot")
    open_wheel("action-after-off-reboot")
    client(owner, "wheel action after-off-reboot")
    wait("the looping action starts on the fresh JVMs", lambda: all(get(role, "action0") == "extra2" for role in peers))
    sample_roll(observer, "looping action before enabling its authored pose", 2.08, 2.46)
    sync_before = {role: state(role) for role in (owner, observer)}
    require(all(report.get("draw0") == first_draw and abs(float(report.get("syncPitch0", "nan"))) < 0.02
                for report in sync_before.values()), "Maid sync response appeared before the gear checkbox")

    open_wheel("gear")
    client(owner, "wheel gear settings")
    client(owner, "settings-edit pose")
    client(owner, "wheel gear radio-settings")
    client(owner, "settings-radio cobalt")
    wait("observer receives typed config via the confirmed maid state", lambda:
         "fixture_radio=cobalt" in get(observer, "values0") and "maid_fixture_pose=1" in get(observer, "values0")
         and "fixture_radio" not in get(observer, "values1") and int(get(owner, "configRequests")) > int(config_count))
    client(owner, "wheel lock on")
    wait("only the selected maid is locked for both clients", lambda: all(
         get(role, "locked0") == "true" and get(role, "locked1") == "false" for role in (owner, observer)))
    client(owner, "escape locked-wheel")
    client(owner, "sneak off locked-wheel")
    sample_roll(observer, "authored setting changed the same looping bone", 2.51, 2.89)
    def typed_pose(role):
        report = state(role)
        return report.get("typedValues0") == "true,true,true" and all(
            abs(abs(float(report.get(f"{probe}_probe0", "nan"))) - expected) < 0.06
            for probe, expected in (("roaming", 17), ("number", 23), ("string", 1)))
    wait("typed roaming, plain numeric timeline and string config reach actual rendered probes", lambda:
         all(typed_pose(role) for role in peers))
    note(f"Wire v15 decoded roaming and plain numeric writes as numbers and the authored radio as a string. "
         f"Observer {observer} rendered 17, 23 and cobalt for maid {maid_uuids[0]} and received {get(observer, 'values0')}.")

    def sync_drawn(role):
        report = state(role)
        return (report.get("draw0") == first_draw and report.get("draw1") == second_draw
                and report.get("uuid0") == maid_uuids[0]
                and report.get("revision0") == sync_before[role]["revision0"]
                and int(report.get("draws0") or 0) > int(sync_before[role]["draws0"])
                and abs(abs(float(report.get("syncPitch0", "nan"))) - math.radians(41)) < 0.03
                and abs(float(report.get("syncPitch1", "nan"))) < 0.02)

    wait("both clients submit the 41-degree @sync response on the same Public maid", lambda:
         all(sync_drawn(role) for role in (owner, observer)), min(args.timeout, 12))
    note(f"The gear checkbox armed one authored ysm.sync(41) timeline event. Owner and observer rendered "
         f"the @sync response on maid {maid_uuids[0]} (revision {get(owner, 'revision0')}, "
         f"X rotations {get(owner, 'syncPitch0')} / {get(observer, 'syncPitch0')} rad), and the other maid stayed at zero.")
    paced("walk", "locked", observer, low=2.51, high=2.89)
    require(get(observer, "action0") == "extra2", "Movement interrupted the locked maid action")

    for round_trip in range(2):
        for texture in ("surface", "accent"):
            public_texture(texture, f"locked-texture-{round_trip + 1}-{texture}")
            require(all(get(role, "draw1") == second_draw for role in peers),
                    "Changing one maid's texture affected the neighbor sharing its body")
    sample_roll(observer, "locked action and authored setting after four texture clicks", 2.51, 2.89)

    late = state(observer)
    server("maid-viewer-away")
    wait("observer loses both tracking entries while owner still sees both maids", lambda:
         get(observer, "tracked") == "false,false" and get(owner, "tracked") == "true,true")
    server("maid-viewer-return")
    wait("fresh observer maid instance has the same confirmed revision and action clock", lambda:
         get(observer, "tracked") == "true,true" and get(observer, "uuid0") == maid_uuids[0]
         and get(observer, "instance0") != late["instance0"] and get(observer, "revision0") == late["revision0"]
         and get(observer, "start0") == late["start0"] and get(observer, "locked0") == "true"
         and get(observer, "action0") == "extra2" and int(get(observer, "draws0")) > int(late["draws0"]))
    sample_roll(observer, "retracked locked Public action with its setting", 2.51, 2.89)

    open_wheel("unlock")
    client(owner, "wheel lock off")
    wait("observer sees unlock", lambda: get(observer, "locked0") == "false")
    client(owner, "escape unlocked-wheel")
    client(owner, "sneak off unlocked-wheel")
    paced("walk", "unlocked", observer, low=0.81, high=1.27)
    wait("movement interrupts the unlocked Public action", lambda: get(observer, "action0") == "")
    before = get(observer, "statePackets0")
    client(observer, "deny-action 0 ordinary")
    wait("fresh observer frames keep rendering after denied action", lambda: get(observer, "draw0") == first_draw)
    sample_roll(observer, "idle after ordinary client's rejected action", 0.16, 0.72)
    require(get(observer, "statePackets0") == before and get(observer, "locked0") == "false"
            and get(observer, "action0") == "", "Non-owner applied a scoped action to the published maid")
    note("Real Shift and Z used the game hit test to open the owner's wheel. The renderer cleared the outline on look-away. The observer rendered the action and changed bone pose from the real gear checkbox. Only that maid kept the action while locked and returned to gait after unlock.")

    # Hold-on-last-frame: verify fresh mesh poses, elapsed game time, actual accepted sound,
    # and Liequan's real sound eligibility during/after expiry.
    server("maid-refocus hold")
    client(owner, "overflow-values bounded")
    wait("accepted lock barrier follows a rejected over-cap merge", lambda: get(observer, "locked0") == "true")
    require("fixture_excess" not in get(observer, "values0") and "fixture_radio=cobalt" in get(observer, "values0"),
            "Merging individually legal values displaced accepted state or exceeded per-maid bound")
    previous = {role: state(role) for role in peers}
    client(owner, "hold terminal")
    wait("accepted finite hold with voice muted while active", lambda: all(
        get(role, "action0") == "extra1" and get(role, "held0") == "true"
        and int(get(role, "end0")) > int(get(role, "gameTime"))
        and get(role, "voice0") == get(role, "aiVoice0") == "false" and get(role, "previewVoice0") == "true" for role in peers), 15)
    wait("owner's authored zero-time sound accepted before expiry", lambda:
         int(get(owner, "sounds0")) > int(previous[owner]["sounds0"])
         and int(get(owner, "start0")) <= int(get(owner, "soundTick0")) < int(get(owner, "end0")), 15)

    def terminal(role):
        return (get(role, "action0") == "extra1" and get(role, "held0") == "true"
                and int(get(role, "gameTime") or 0) >= int(get(role, "end0") or 1) + 10
                and abs(abs(float(get(role, "roll0") or "nan")) - math.radians(164)) < 0.06
                and get(role, "voice0") == get(role, "aiVoice0") == "true" and get(role, "draw0") == first_draw
                and get(role, "uuid0") == maid_uuids[0] and get(role, "entityId0") == get(role, "wireEntityId0")
                and get(role, "playRevision0") == get(role, "revision0"))

    wait("terminal held pose and native voice restored", lambda: all(terminal(role) for role in peers))
    sound_counts = {role: int(get(role, "sounds0")) for role in peers}
    time_before = int(get(observer, "gameTime"))
    native_before = get(observer, "nativeFrames0")
    client(observer, "look-away hold")
    away = state(observer)
    wait("same tracked entity spends over 120 game ticks outside camera", lambda:
         int(get(observer, "gameTime")) >= time_before + 125 and get(observer, "tracked") == "true,true")
    require(get(observer, "instance0") == away["instance0"] and int(get(observer, "draws0")) <= int(away["draws0"]) + 1,
            "Maid was replaced or kept rendering while the observer was looking away")
    client(observer, "aim 0 hold-return")
    wait("return camera submits the held custom body again", lambda: terminal(observer)
         and int(get(observer, "draws0")) > int(away["draws0"]) + 1)
    require(get(observer, "nativeFrames0") == native_before and all(int(get(role, "sounds0")) == sound_counts[role] for role in peers),
            "Held action replayed its sound or submitted a native body during camera return")
    note("Held pose, authored sound, native voice after expiry and 125-tick same-tracker camera return verified.")
    join_late_viewer()
    server("maid-late-near")
    wait("late third TCP client draws held terminal pose without replaying its sound", lambda:
         terminal("ViewerB") and typed_pose("ViewerB") and get("ViewerB", "sounds0") == "0")
    restart(observer)
    server("maid-refocus observer-reconnect")
    wait("observer process reconnect resumes held pose silently", lambda: terminal(observer) and get(observer, "sounds0") == "0")
    restart(owner)
    server("maid-refocus owner-reconnect")
    wait("owner process reconnect resumes held pose silently", lambda: terminal(owner) and get(owner, "sounds0") == "0")
    server("maid-save motion-restart")
    signals, watch = reboot()
    server("maid-stage motion-restart")
    server("maid-recover " + " ".join(maid_uuids))
    server("maid-late-near motion-restart")
    wait("all three peers recover held terminal pose without replaying start sound after dedicated restart", lambda:
         all(terminal(role) and typed_pose(role) and get(role, "sounds0") == "0"
             and get(role, "persistActions") == get(role, "resumed0") == "true"
             for role in (*peers, "ViewerB")))
    note("Terminal hold silently resumed in a true late join, observer reconnect, owner reconnect and dedicated JVM restart.")
    server("maid-refocus final")
    client(owner, "stop-held mounts")
    wait("held action clears before native mount checks", lambda: all(not get(role, "action0") for role in peers))
    server("maid-health 7.25")
    wait("real health is evaluated into authored geometry", lambda: all(
        abs(abs(float(get(role, "health_probe0") or "nan")) - 7.25) < 0.05
        and abs(float(get(role, "health0") or "nan") - 7.25) < 0.05 for role in peers))
    for mount in ("touhou_little_maid:chair", "touhou_little_maid:broom", "minecraft:minecart"):
        server(f"maid-mount {mount}")
        mount_id = (signals / "maid-mount-id").read_text()
        hip_y = 0.0725 if mount.endswith(":chair") else 0.01
        wait(f"real {mount} rider renders the seated pose at the mount attachment", lambda: all(
            get(role, "vehicle0") == mount_id and get(role, "passenger0") == "true"
            and get(role, "clip0").endswith(" -> sit") and get(role, "draw0") == first_draw
            and abs(float(get(role, "footLift0") or "nan") - 6.0) < 0.06
            and abs(float(get(role, "hipWorldY0") or "nan") - hip_y) < 0.025
            and abs(float(get(role, "footWorldY0") or "nan") - (hip_y - 0.375)) < 0.025 for role in peers))
        note(f"{mount}: placed the seated hips at the native attachment; observer hip={get(observer, 'hipWorldY0')} and feet={get(observer, 'footWorldY0')} blocks relative to attachment.")
        server(f"maid-dismount {mount}")
        wait(f"dismount from {mount}", lambda: all(get(role, "passenger0") == "false" for role in peers))
    server("maid-cake chase")
    wait("native AI pursues its owner's cake while rendered gait is walk or run", lambda:
         get(observer, "begging0") == "true" and float(get(observer, "walkSpeed0") or 0) > 0.025
         and get(observer, "clip0").endswith((" -> walk", " -> run")), min(args.timeout, 20))
    server("maid-cake-finish reset")
    note("The real AI pursued cake held by its owner and the observer selected a moving gait while begging was active.")
    server("maid-arrow")
    wait("both clients bind a rendered vanilla arrow to the exact Public maid and model revision", lambda:
         all(get(role, "maidArrow") == f"{maid_uuids[0]}:{get(role, 'revision0')}" for role in (owner, observer)))
    note(f"Both clients bound the actual arrow to maid {maid_uuids[0]} and her authored Public projectile model.")

    server("maid-player-in-view")
    client(owner, "player-public publish-seat-look")
    wait("own player is in Public mode", lambda: get(owner, "selfMode") == "PUBLIC")
    client(owner, "player-select maid-b")
    wait("observer has assembled the player's distinct LOOK", lambda: len(get(observer, "playerLook")) == 64
         and get(observer, "playerLookReady") == "true" and get(owner, "playerUploadHeader") == look_header)
    shared_hash = get(observer, "playerLook")
    wait("player and original maid bodies are both preserved", lambda: len(bodies()) == 2)
    confirmed_body = next(body for body in bodies() if body != blob)
    require(hashlib.sha256(confirmed_body.read_bytes()).hexdigest() == shared_hash, "Observed player LOOK does not match saved body")
    before_reuse = {role: model_work(role) for role in peers}
    client(observer, "reject-look " + shared_hash)
    wait("an ordinary nonowner cannot attach a digest to the maid", lambda: get(observer, "result") == "-8000:false:denied")
    open_maid(1, "reuse-player-look")
    card("maid-b", "reuse-player-look")
    wait("the maid card applies the approved LOOK directly", lambda: all(get(role, "sha1") == shared_hash for role in peers)
         and get(owner, "screen") == "MaidModelScreen")
    close_maid(1, "reuse-player-look")
    second_draw = f"showcase:{shared_hash}:surface"
    wait("both clients draw the same player LOOK on the maid", lambda: all(get(role, "draw1") == second_draw for role in peers))
    shared_maid = json.loads(blob.with_name(f"maid-{maid_uuids[1]}.json").read_text())
    require(shared_maid["blob"] == confirmed_body.stem and model_work(owner)[:3] == before_reuse[owner][:3]
            and model_work(observer) == before_reuse[observer],
            "Applying the confirmed player LOOK repacked, reuploaded or repulled a warm body")
    open_maid(1, "reused-look-texture")
    textures(f"showcase:{shared_hash}", "surface", "reused-look-texture")
    choose_texture("accent", "reused-look-texture")
    wait("the new maid texture is confirmed without modifying the player", lambda: all(
         get(role, "wireTexture1") == "accent" for role in peers))
    close_maid(1, "reused-look-texture")
    revision = get(observer, "revision1")
    previous_reply = get(owner, "result")
    client(owner, "reselect-player-look keep-texture")
    wait("reusing the same body again acknowledges without resetting texture or revision", lambda:
         get(owner, "result").endswith(":true:published") and get(owner, "result") != previous_reply
         and get(observer, "wireTexture1") == "accent" and get(observer, "revision1") == revision)
    second_draw = f"showcase:{shared_hash}:accent"
    client(owner, "player-local withdraw-player-look")
    wait("maid keeps the shared body after the player withdraws", lambda: get(owner, "selfMode") == "LOCAL"
         and confirmed_body.is_file() and get(observer, "draw1") == second_draw)
    note("Applying the owner's exact approved player LOOK to a maid used the same blob with zero packing, offers, upload bytes, or warm observer downloads. A nonowner was denied.")
    server("maid-refocus cold-replacement")
    server("op-viewer-a cold-picker")
    wait("the observer can edit the nearby maid as OP", lambda: get(observer, "edit1") == "true")
    wait("observer draws the current maid body before replacement", lambda: get(observer, "draw1") == second_draw)
    server("maid-cutover-arrow")
    client(owner, "cutover-values")
    wait("second maid arrow evaluates the approved roaming value", lambda: get(observer, "cutoverScale") == "1.5")
    previous = state(observer)
    client(observer, f"cutover-arm {maid_uuids[1]} {second_draw}")
    client(owner, "upload-barrier maid-cutover")
    open_maid(1, "cold-replacement")
    card("maid-cutover", "cold-replacement")
    client(owner, "confirm cold-replacement")
    close_maid(1, "cold-replacement")
    wait("server acknowledges the maid selection before offering its new body", lambda: bool(get(owner, "heldUploadIntent")))
    wait("observer renders the old maid repeatedly while the upload is withheld", lambda:
         int(get(observer, "draws1")) >= int(previous["draws1"]) + 20 and get(observer, "draw1") == second_draw)
    require(get(observer, "sha1") == shared_hash and get(observer, "cutoverWrongFrames") == "0"
            and get(observer, "heldPullRevision") == "" and get(owner, "draw1") == second_draw,
            "Preparing the maid's new upload replaced its existing body")
    note("The maid kept the old approved appearance on both sides while the replacement upload was withheld.")
    client(owner, "upload-release cold-replacement")
    wait("the new maid revision reaches the observer and its cold body request is withheld", lambda:
         get(observer, "wireModel1").endswith("maid-cutover") and get(observer, "sha1") != shared_hash
         and get(observer, "heldPullRevision") == get(observer, "revision1"))
    assert_pending_frames(wait, state, observer, previous["down"])
    wait("old maid arrow rendered during withheld pull", lambda: int(get(observer, "cutoverArrowDraws")) >= 20)
    held = state(observer)
    note(f"Maid arrow during withheld pull: draws={held['cutoverArrowDraws']} wrong binding={held['cutoverAttachmentErrors']} "
         f"scale={held['cutoverScale']} (before={previous['cutoverScale']}).")
    require(held["cutoverAttachmentErrors"] == "0" and held["cutoverScale"] == "1.5",
            "The old maid arrow did not retain its matching revision and values")
    client(observer, "cutover-picker 1 cold")
    wait("the current picker label names the applied maid while its replacement body is cold", lambda:
         "maid-cutover" in get(observer, "pickerName") and get(observer, "pickerPreview") == ""
         and int(get(observer, "queries1") or 0) > int(previous["queries1"]))
    require(get(observer, "down") == previous["down"], "The picker loaded a body during the cold-label assertion")
    client(observer, "world cold-picker")
    second_draw = f"showcase:{get(observer, 'sha1')}:surface"
    client(observer, f"cutover-release {second_draw}")
    wait("the observer submits at least 20 frames of the new maid body", lambda:
         int(get(observer, "cutoverNewFrames") or 0) >= 20)
    wait("replacement maid without arrow model releases the old attachment", lambda: get(observer, "cutoverScale") == "vanilla")
    after = state(observer)
    require(after["cutoverAttachmentErrors"] == after["cutoverPoseErrors"] == "0",
            "A held maid arrow frame used the wrong binding or pose")
    require(after["uuid1"] == maid_uuids[1] and after["instance1"] == previous["instance1"]
            and after["cutoverWrongFrames"] == "0" and int(after["down"]) > int(previous["down"]),
            f"Maid replacement submitted a native or wrong body or reverted after cutover: {after}")
    note(f"Maid replacement kept {after['cutoverWaitingFrames']} observed old-body frames while the pull was held, "
         f"then submitted {after['cutoverNewFrames']} new-body frames on the same tracked entity with zero mismatches.")
    client(observer, "cutover-picker 1 loaded")
    wait("the current picker retains the applied name and binds the loaded replacement model", lambda:
         "maid-cutover" in get(observer, "pickerName") and get(observer, "pickerPreview") == second_draw.rsplit(":", 1)[0])
    client(observer, "world loaded-picker")
    server("deop-viewer-a cold-picker")
    note("The maid picker showed the confirmed replacement name while the requested body was cold and bound that exact model once loaded.")
    server("maid-refocus final-vanilla")

    for index in (0, 1):
        open_maid(index, f"final-vanilla-{index}")
        mode("VANILLA", f"final-{index}")
        close_maid(index, f"final-vanilla-{index}")
        wait(f"maid {index} returns to its exact native body", lambda: both_mode("VANILLA", index)
             and all(stays_original(role, index) for role in (owner, observer)))
        if index == 0:
            require(get(observer, "draw1") == second_draw and blob.is_file(), "Vanilla changed another maid's retained body")
            wait("withdrawal releases the still-owned arrow on both clients", lambda:
                 all(get(role, "maidArrow") == f"{maid_uuids[0]}:vanilla" for role in (owner, observer)))
    if args.evidence_dir:
        screenshot(observer, "restored-bodies")

    # Exercise a stale private texture after an ordinary model refresh.
    open_maid(0, "local-texture-refresh")
    mode("LOCAL", "local-texture-refresh")
    card("maid-b", "local-texture-refresh")
    wait("local texture editing is ready", lambda: get(owner, "model0").endswith("maid-b")
         and get(owner, "textureButton") == "true")
    textures("maid-b", get(owner, "texture0"), "local-texture-refresh")
    choose_texture("accent", "local-texture-refresh")
    close_maid(0, "local-texture-refresh")
    wait("the selected private accent texture is actually drawn", lambda: get(owner, "draw0").endswith("maid-b:accent"))
    previous = {role: model_work(role) for role in peers}
    folder = work / owner / "config/openysm_showcase_client/models/custom/maid-b"
    assert folder.resolve(strict=True) == folder
    source = folder / "accent.png"
    moved = work / "removed-fixture-accent.png"
    assert source.resolve(strict=True) == source and not moved.exists() and moved.resolve() == moved
    source.rename(moved)
    replacement = folder / "recovered.png"
    with replacement.open("xb") as out:
        out.write(moved.read_bytes())
    manifest = folder / "ysm.json"
    data = json.loads(manifest.read_text())
    data["files"]["player"]["texture"] = ["surface.png", "recovered.png"]
    manifest.write_text(json.dumps(data), encoding="utf-8")
    open_maid(0, "local-refresh-fallback")
    client(owner, "refresh-models local-refresh-fallback")
    wait("the refreshed private model still has an editable preview", lambda:
         get(owner, "localRefresh") == "COMPLETE" and get(owner, "textureButton") == "true")
    textures("maid-b", "surface", "removed-texture-fallback")
    choose_texture("recovered", "local-refresh-recovery")
    close_maid(0, "local-refresh-recovery")
    wait("the recovered private texture is drawn", lambda: get(owner, "draw0").endswith("maid-b:recovered"))
    require(stays_original(observer, 0) and stays_original(observer, 1)
            and all(model_work(role) == previous[role] for role in peers), "Private refresh changed network state")
    note("Removing the selected private maid texture and refreshing the catalog kept the model editable with its default texture. Selecting the replacement texture changed only this local maid, without LOOK traffic.")
