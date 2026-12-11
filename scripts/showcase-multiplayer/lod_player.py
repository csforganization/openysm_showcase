"""Third-person and actual picker output under the same distance-only LOD policy."""

import csv
import json
import math
from collections import defaultdict

from scenario import make_model, require


def stage_player_lod(server, viewer):
    for instance, storage, source_dir, name in (
        (viewer, "openysm_showcase_client", "custom", "showcase-fixture"),
        (server, "openysm_showcase_server", "public-models", "showcase-directory"),
    ):
        make_model(instance, name=name, storage=storage, source_dir=source_dir, size=64, opaque_texture=True)
        root = instance / "config" / storage
        folder = (root / "models" if instance == viewer else root) / source_dir / name
        geometry_file = folder / "main.json"
        geometry = json.loads(geometry_file.read_text(encoding="utf-8"))
        bones = geometry["minecraft:geometry"][0]["bones"]
        bones[0]["name"] = "fixture_crown"  # Avoid inherited behavior-bearing head tracks.
        for index in range(4):
            x = (index - 2) * 5
            details = [{"origin": [x + j % 4, 8 + j // 4, -4], "size": [1, 1, 1], "uv": [0, 0]} for j in range(12)]
            bones.append({"name": f"strand_{index}", "pivot": [x + 2, 10, 0],
                          "cubes": [{"origin": [x, 7, -3], "size": [4, 13, 6], "uv": [0, 0]}, *details]})
        geometry_file.write_text(json.dumps(geometry), encoding="utf-8")
        (folder / "main.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
            "idle": {"loop": True, "animation_length": 4, "bones": {
                "strand_0": {"rotation": ["math.sin(q.anim_time * 220) * 15", 0, 0]},
            }},
        }}), encoding="utf-8")
        (folder / "ysm.json").write_text(json.dumps({
            "properties": {"default_texture": "surface", "preview_animation": "idle"},
            "files": {"player": {"model": {"main": "main.json", "arm": "arm.json"},
                                  "texture": "surface.png", "animation": {"main": "main.animation.json"}}},
        }), encoding="utf-8")
    config = viewer / "config/openysm_showcase_client-client.toml"
    config.parent.mkdir(parents=True, exist_ok=True)
    config.write_text("[general]\nLodOptimization = false\nLodAnimation = true\nLodGeometry = true\n"
                      "LodCrowdTrigger = false\nLodFpsTrigger = false\nLodDistanceTrigger = true\nLodDistanceBlocks = 8\n"
                      "UseCompatibilityRenderer = false\n", encoding="utf-8")


def run_player_lod(args, work, signals, watch, marker, wait_for):
    def apply(request, response, action):
        marker(signals, request, action)
        ack = signals / response
        wait_for(action, lambda: ack.is_file() and ack.read_text() == action, watch, args.timeout)

    def server(action):
        apply("server-action", "server-applied", action)

    def viewer(action):
        apply("action-ViewerA", "applied-ViewerA", action)

    server("lod-player-stage")
    server("directory")
    viewer("local")
    viewer("select")
    viewer("motion-camera")
    viewer("model-menu lod-player")
    outputs = {}
    for phase in ("off", "on", "restored"):
        marker(signals, "lod-player-phase", phase)
        data = signals / f"lod-player-{phase}.csv"
        wait_for(f"complete player LOD submissions: {phase}", data.is_file, watch, args.timeout)
        outputs[phase] = data
    results = {phase: summarize_player_phase(data, phase) for phase, data in outputs.items()}
    for subject, off in results["off"].items():
        for phase in ("on", "restored"):
            current = results[phase][subject]
            require(current["texture"] == off["texture"] and current["original_quads"] == off["original_quads"],
                    f"{subject} changed source geometry or texture in {phase}")
    (work / "lod-player-report.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    print("Player LOD: " + json.dumps(results), flush=True)


def summarize_player_phase(data, phase):
    subjects = ("self_world", "publisher_world", "picker_current", "picker_card")
    frames = defaultdict(list)
    by_subject = defaultdict(list)
    with data.open(newline="", encoding="utf-8") as handle:
        for row in csv.DictReader(handle):
            frames[int(row["frame"])].append(row)
            by_subject[row["kind"]].append(row)
    require(len(frames) == 80 and all(sorted(row["kind"] for row in rows) == sorted(subjects)
                                      and len({row["world_frame"] for row in rows}) == 1 for rows in frames.values()),
            f"{phase}: all four bodies were not submitted together for 80 frames")
    result = {}
    for subject in subjects:
        rows = by_subject[subject]
        require(all(row["preview"] == ("true" if subject.startswith("picker_") else "false") for row in rows),
                f"{phase}: {subject} was observed in the wrong rendering pass")
        reduced = subject == "publisher_world" and phase == "on"
        quads = {int(row["mesh_quads"]) for row in rows}
        original_quads = {int(row["original_quads"]) for row in rows}
        require(len(quads) == len(original_quads) == 1 and min(quads) > 0, f"{phase}: unstable mesh for {subject}")
        require(all(row["original_mesh"] == ("false" if reduced else "true")
                    and int(row["draw_submissions"]) > 0 for row in rows)
                and (min(quads) < min(original_quads) if reduced else quads == original_quads),
                f"{phase}: wrong submitted detail for {subject}")
        textures = {row["texture"] for row in rows}
        require(len(textures) == 1 and all(row["authored_texture"] == "true" and row["texture_name"] == "surface"
                                           and row["texture"] == row["expected_texture"] for row in rows),
                f"{phase}: wrong texture for {subject}")
        if subject.endswith("world"):
            distances = [float(row["distance_sq"]) for row in rows]
            require(all(math.isfinite(distance) and distance > 64.0 for distance in distances),
                    f"{phase}: {subject} never cleared the near guard throughout the window")
        pose_fields = [f"strand_{kind}{axis}" for kind in "rts" for axis in "xyz"]
        poses = [tuple(float(row[field]) for field in pose_fields) for row in rows]
        require(all(math.isfinite(n) for pose in poses for n in pose), f"{phase}: non-finite pose for {subject}")
        moving = [max(abs(current - prior) for prior, current in zip(before, after)) > 1e-5
                  for before, after in zip(poses, poses[1:])]
        require(sum(moving) > 1, f"{phase}: submitted pose did not animate for {subject}")
        samples = sum(row["sample_pose"] == "true" for row in rows)
        reuses = sum(row["sample_pose"] == "false" for row in rows)
        require(samples > 0 and (reuses > 0 if reduced else reuses == 0),
                f"{phase}: wrong pose cadence for {subject}: {samples} samples/{reuses} reuses")
        if reduced:
            reuse_matches = [row["reuse_matches_sample"] for row in rows if row["sample_pose"] == "false"]
            require("true" in reuse_matches and "false" not in reuse_matches,
                    f"{phase}: publisher pose did not match a preceding sample on explicit reuse")
        result[subject] = {"submitted_quads": min(quads), "original_quads": min(original_quads),
                           "texture": next(iter(textures)), "samples": samples, "reuses": reuses,
                           "unobserved_evaluations": len(rows) - samples - reuses, "moving_pose_pairs": sum(moving)}
        if subject.endswith("world"):
            result[subject]["min_distance_squared"] = round(min(distances), 2)
    return result
