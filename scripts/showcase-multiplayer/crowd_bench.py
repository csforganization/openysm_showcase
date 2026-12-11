"""Fixed-camera runtime LOD workload. Each run starts an empty instance and JVM."""
import csv
import json
import math
import uuid

from scenario import make_model, require


BODIES = 24
MODELS = 6
STEADY_FRAMES = 80


def stage_crowd(server, client, mode):
    subjects = [uuid.uuid5(uuid.NAMESPACE_OID, f"openysm-showcase-crowd-{i}") for i in range(BODIES)]
    for i in range(MODELS):
        name = f"crowd-{i}"
        make_model(server, name=name, storage="openysm_showcase_server", source_dir="public-models",
                   size=256, seed=4602 + i, opaque_texture=True)
        folder = server / "config/openysm_showcase_server/public-models" / name
        path = folder / "main.json"
        geometry = json.loads(path.read_text(encoding="utf-8"))
        bones = geometry["minecraft:geometry"][0]["bones"]
        # Same geometry on every entity; distinct textures keep directory/texture preparation genuinely cold.
        # Each 4x5x4 limb has one dominant cube plus eight one-pixel details that can be removed safely.
        pose = {}
        for index in range(16):
            col, row = index % 4, index // 4
            x, y = (col - 2) * 4, row * 5 + 1
            bone = f"strand_{index}"
            cubes = [{"origin": [x, y, -2], "size": [4, 5, 4], "uv": [8, 0]}]
            cubes += [{"origin": [x + j % 4, y + 1 + j // 4, -3], "size": [1, 1, 1], "uv": [0, 0]}
                      for j in range(8)]
            bones.append({"name": bone, "pivot": [x + 2, y + 2, 0], "cubes": cubes})
            pose[bone] = {"rotation": [f"math.sin(q.anim_time * 220 + {index * 6}) * 9", 0, 0]}
        path.write_text(json.dumps(geometry), encoding="utf-8")
        (folder / "main.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": {
            "idle": {"loop": True, "animation_length": 4, "bones": pose},
        }}), encoding="utf-8")
    records = server / "world/openysm_showcase_server/saved-looks"
    records.mkdir(parents=True)
    for index, subject in enumerate(subjects):
        (records / f"maid-{subject}.json").write_text(json.dumps({
            "model": f"crowd-{index % MODELS}", "texture": "surface", "maidMode": "PUBLIC",
        }), encoding="utf-8")

    config = client / "config/openysm_showcase_client-client.toml"
    config.parent.mkdir(parents=True, exist_ok=True)
    config.write_text("[general]\n" + "\n".join(f"{key} = {value}" for key, value in {
        "LodOptimization": str(mode != "off").lower(),
        "LodAnimation": str(mode in ("animation", "both")).lower(),
        "LodGeometry": str(mode in ("geometry", "both")).lower(),
        "LodCrowdTrigger": "true", "LodCrowdCount": "8",
        "LodDistanceTrigger": "false", "LodFpsTrigger": "false",
        "UseCompatibilityRenderer": "false", "ShowcaseModelMemoryMB": "64",
    }.items()) + "\n", encoding="utf-8")
    return subjects


def frame_summary(frames):
    times = sorted(row["interval_ns"] / 1e6 for row in frames if row["interval_ns"] > 0)
    require(times, "No timed benchmark frames")
    return {"frames": len(times), **{f"p{p}_ms": round(times[math.ceil(p * len(times) / 100) - 1], 3)
                                   for p in (50, 95, 99, 100)},
            "over_50ms": sum(time > 50 for time in times), "over_100ms": sum(time > 100 for time in times)}


def run_crowd(args, work, signals, watch, marker, wait_for, subjects):
    def server(action):
        marker(signals, "server-action", action)
        proof = signals / "server-applied"
        wait_for(action.split()[0], lambda: proof.is_file() and proof.read_text() == action, watch, args.timeout)

    server("crowd-camera")
    marker(signals, "crowd-bench-arm", "1")
    wait_for("observer begins frame capture", (signals / "crowd-bench-started").is_file, watch, args.timeout)
    server("crowd-spawn " + " ".join(map(str, subjects)))
    data = signals / "crowd-bench-frames"
    wait_for("cold and steady crowd frames", data.is_file, watch, args.timeout)
    with data.open(newline="", encoding="utf-8") as handle:
        frames = [{key: int(value) for key, value in row.items()} for row in csv.DictReader(handle)]
    require(len(frames) >= STEADY_FRAMES + 30, f"Too few recorded frames ({len(frames)})")
    complete = [i for i, row in enumerate(frames) if row["near_bodies"] == 1 and row["far_bodies"] == BODIES - 1]
    require(complete, f"No frame submitted all {BODIES} bodies; maximum was "
                      f"{max(row['near_bodies'] + row['far_bodies'] for row in frames)}")
    steady = frames[-STEADY_FRAMES:]
    require(complete[-STEADY_FRAMES:] == list(range(len(frames) - STEADY_FRAMES, len(frames))),
            f"All {BODIES} bodies were not present throughout the steady window")
    require(all(row["near_reduced_bodies"] == 0 for row in frames), "Protected near maid was geometrically reduced")
    expected_reduced = BODIES - 1 if args.crowd_bench in ("geometry", "both") else 0
    require(all(row["reduced_bodies"] == expected_reduced for row in steady),
            f"Steady window did not draw {expected_reduced} reduced maids per frame: "
            f"{sorted({row['reduced_bodies'] for row in steady})}")
    require(all(row["mesh_vertices"] > 0 for row in steady) and sum(row["pose_samples"] for row in steady) > 0,
            "No steady geometry or animation samples were captured")
    active, inactive = ("native_draws", "java_draws") if args.native else ("java_draws", "native_draws")
    require(all(row[active] >= BODIES and row[inactive] == 0 for row in steady),
            f"Steady body draws did not all use the requested backend: {active}")
    cold_end = complete[0]
    first_body = next(i for i, row in enumerate(frames) if row["near_bodies"] + row["far_bodies"] > 0)
    ready = next((row["frame"] for row in frames if row["reduced_bodies"] == expected_reduced
                  and row["near_bodies"] == 1 and row["far_bodies"] == BODIES - 1), None)
    output = {"mode": args.crowd_bench, "renderer": (signals / "renderer-ViewerA").read_text(),
              "subjects": BODIES, "models": MODELS, "first_body_frame": frames[first_body]["frame"],
              "first_all_bodies_frame": frames[cold_end]["frame"], "first_all_target_meshes_frame": ready,
              "capture_to_all_bodies_ms": round(sum(row["interval_ns"] for row in frames[:cold_end + 1]) / 1e6, 3),
              "first_to_all_bodies_ms": round(sum(row["interval_ns"] for row in frames[first_body + 1:cold_end + 1]) / 1e6, 3),
              "cold": frame_summary(frames[:cold_end + 1]), "steady": frame_summary(steady),
              "steady_pose_samples_per_frame": sum(row["pose_samples"] for row in steady) / STEADY_FRAMES,
              "steady_mesh_vertices_per_frame": sum(row["mesh_vertices"] for row in steady) / STEADY_FRAMES,
              "steady_reduced_bodies_per_frame": expected_reduced}
    (work / "crowd-report.json").write_text(json.dumps(output, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(output), flush=True)
