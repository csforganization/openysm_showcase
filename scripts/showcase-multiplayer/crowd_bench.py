"""Fixed-camera runtime LOD workload. Each run starts an empty instance and JVM."""
import csv
import json
import math
import uuid

from scenario import make_model, require


BODIES = 24
MODELS = 6
STEADY_FRAMES = 80
# texture_upload is a nested component of texture, not additive.
RESOURCE_STAGES = ("texture", "texture_upload", "native_cache", "directory_install")
LARGE_TEXTURE_COUNTS = ("texture_large_upload_count", "texture_large_sync_count", "texture_large_worker_count")


def stage_crowd(server, client, mode, verify_motion=False, texture_size=256, mesh_details=8):
    require(mesh_details in (8, 64), "Unsupported number of detail cubes per strand")
    subjects = [uuid.uuid5(uuid.NAMESPACE_OID, f"openysm-showcase-crowd-{i}") for i in range(BODIES)]
    for i in range(MODELS):
        name = f"crowd-{i}"
        make_model(server, name=name, storage="openysm_showcase_server", source_dir="public-models",
                   size=texture_size, seed=4602 + i, opaque_texture=True)
        folder = server / "config/openysm_showcase_server/public-models" / name
        path = folder / "main.json"
        geometry = json.loads(path.read_text(encoding="utf-8"))
        bones = geometry["minecraft:geometry"][0]["bones"]
        # This procedural fixture has its own animation tracks, not the default model's behavior-bearing head tracks.
        bones[0]["name"] = "crowd_crown"
        # Same geometry on every entity; distinct textures keep directory/texture preparation genuinely cold.
        # Keep the same dominant cube and the original first eight details. The large mesh adds
        # unit cubes on a 4x4x4 lattice that share the same opaque material and simplify away.
        pose = {}
        for index in range(16):
            col, row = index % 4, index // 4
            x, y = (col - 2) * 4, row * 5 + 1
            bone = f"strand_{index}"
            cubes = [{"origin": [x, y, -2], "size": [4, 5, 4], "uv": [8, 0]}]
            cubes += [{"origin": [x + j % 4, y + 1 + (j // 4) % 4, -3 - j // 16],
                       "size": [1, 1, 1], "uv": [0, 0]} for j in range(mesh_details)]
            bones.append({"name": bone, "pivot": [x + 2, y + 2, 0], "cubes": cubes})
            pose[bone] = {"rotation": [f"math.sin(q.anim_time * 220 + {index * 6}) * 9", 0, 0]}
        idle = {"loop": True, "animation_length": 4, "bones": pose}
        if verify_motion:
            if i == 1:
                idle["timeline"] = {str(tick / 20): ["v.crowd_events = (v.crowd_events ?? 0) + 1;"] for tick in range(1, 80)}
            if i == 2:
                # The controller event consumes the currently applied pose, not just an animation-clock value.
                idle["timeline"] = {str(tick / 20): ["v.crowd_bone_read = ysm.bone_rot('strand_0').x;"] for tick in range(1, 80)}
            if i == 3:
                bones.append({"name": "SeatLocator", "pivot": [0, 12, 0]})
                pose["SeatLocator"] = {"position": [0, "math.sin(q.anim_time * 220) * 2", 0]}
                sit_pose = dict(pose, strand_0=dict(pose["strand_0"], position=[0, "math.sin(q.anim_time * 220) * 2", 0]))
            if i == MODELS - 1:
                pose["strand_0"]["rotation"][2] = "v.crowd_bone_writes = (v.crowd_bone_writes ?? 0) + 1; return 0;"
        path.write_text(json.dumps(geometry), encoding="utf-8")
        animations = {"idle": idle}
        if verify_motion and i == 3:
            animations["sit"] = {"loop": True, "animation_length": 4, "bones": sit_pose}
        (folder / "main.animation.json").write_text(json.dumps({"format_version": "1.8.0", "animations": animations}), encoding="utf-8")
    records = server / "world/openysm_showcase_server/saved-looks"
    records.mkdir(parents=True)
    for index, subject in enumerate(subjects):
        (records / f"maid-{subject}.json").write_text(json.dumps({
            "model": f"crowd-{index % MODELS}", "texture": "surface", "maidMode": "PUBLIC",
        }), encoding="utf-8")

    configure_client(client, mode)
    return subjects


def configure_client(client, mode):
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


def frame_summary(frames):
    times = sorted(row["interval_ns"] / 1e6 for row in frames if row["interval_ns"] > 0)
    require(times, "No timed benchmark frames")
    return {"frames": len(times), **{f"p{p}_ms": round(times[math.ceil(p * len(times) / 100) - 1], 3)
                                   for p in (50, 95, 99, 100)},
            "over_50ms": sum(time > 50 for time in times), "over_100ms": sum(time > 100 for time in times)}


def cold_resources(frames):
    def millis(nanos):
        return round(nanos / 1e6, 3)

    return {
        "stages": {stage: {"calls": sum(row[f"{stage}_count"] for row in frames),
                           "total_ms": millis(sum(row[f"{stage}_ns"] for row in frames)),
                           "max_interval_ms": millis(max(row[f"{stage}_ns"] for row in frames))}
                   for stage in RESOURCE_STAGES},
        "large_texture_counts": {key: sum(row[key] for row in frames) for key in LARGE_TEXTURE_COUNTS},
        "worst_intervals": [
            {"frame": row["frame"], "ms": millis(row["interval_ns"]), "custom_bodies": row["near_bodies"] + row["far_bodies"],
             **{f"{stage}_ms": millis(row[f"{stage}_ns"]) for stage in RESOURCE_STAGES},
             **{key: row[key] for key in LARGE_TEXTURE_COUNTS}}
            for row in sorted(frames, key=lambda row: row["interval_ns"], reverse=True)[:5]
        ],
    }


def capture_reveal(args, signals, watch, marker, wait_for, subjects):
    def server(action):
        marker(signals, "server-action", action)
        proof = signals / "server-applied"
        wait_for(action.split()[0], lambda: proof.is_file() and proof.read_text() == action, watch, args.timeout)

    server("crowd-camera")
    server("crowd-warm")
    wait_for("ordinary maid renders for 40 consecutive frames", (signals / "crowd-bench-warmed").is_file, watch, args.timeout)
    server("crowd-hide")
    wait_for("observer's camera turns away", (signals / "crowd-bench-hidden").is_file, watch, args.timeout)
    server("crowd-spawn " + " ".join(map(str, subjects)))
    marker(signals, "crowd-bench-arm", "1")
    wait_for("all maids tracked off-camera and observer begins capture",
             (signals / "crowd-bench-started").is_file, watch, args.timeout)
    server("crowd-reveal")
    data = signals / "crowd-bench-frames"
    wait_for("cold and steady crowd frames", data.is_file, watch, args.timeout)
    return read_frames(data)


def read_frames(data):
    with data.open(newline="", encoding="utf-8") as handle:
        return [{key: int(value) for key, value in row.items()} for row in csv.DictReader(handle)]


def run_crowd(args, work, signals, watch, marker, wait_for, subjects):
    frames = capture_reveal(args, signals, watch, marker, wait_for, subjects)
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
    require(all(row["mesh_vertices"] > 0 for row in steady), "No steady geometry was captured")
    require(all(row["near_reduced_pose_bodies"] == 0 for row in frames), "Protected near maid entered animation LOD")
    near_pose_samples = sum(row["near_pose_samples"] for row in steady)
    require(0 < near_pose_samples <= STEADY_FRAMES, "No normal pose cadence observed for the near maid")
    far_pose_samples = sum(row["pose_samples"] - row["near_pose_samples"] for row in steady)
    animated_lod = args.crowd_bench in ("animation", "both")
    # In the motion variant eight effectful/pose-reading models and two seat-contact subjects keep full animations.
    expected_animation = ((BODIES - 1 - (10 if args.crowd_verify_motion else 0)) if animated_lod else 0)
    require(all(row["reduced_pose_bodies"] == expected_animation for row in steady), "Unexpected far animation tier")
    require(far_pose_samples > 0, "No far pose samples were observed")
    if animated_lod:
        require(far_pose_samples < (BODIES - 1) * near_pose_samples, "Animation LOD did not lower the far pose cadence")
    else:
        # Normal refresh caps allow different sample phases. Check aggregate cadence, not one sample per frame.
        require(far_pose_samples >= (BODIES - 1) * near_pose_samples * 0.75,
                "Full-detail far poses sampled materially less often than the protected near pose")
    active, inactive = ("native_draws", "java_draws") if args.native else ("java_draws", "native_draws")
    require(all(row[active] >= BODIES and row[inactive] == 0 for row in steady),
            f"Steady body draws did not all use the requested backend: {active}")
    cold_end = complete[0]
    reveal = next((i for i, row in enumerate(frames) if row["revealed"]), None)
    require(reveal is not None and 0 < reveal <= cold_end, "No turning boundary was observed before all models arrived")
    require(all(row["near_bodies"] + row["far_bodies"] + row["directory_install_count"] == 0 for row in frames[:reveal]),
            "Custom bodies drew or directory assets installed before the camera reveal")
    first_body = next(i for i, row in enumerate(frames) if row["near_bodies"] + row["far_bodies"] > 0)
    ready = next((row["frame"] for row in frames if row["reduced_bodies"] == expected_reduced
                  and row["near_bodies"] == 1 and row["far_bodies"] == BODIES - 1), None)
    cold = frames[reveal:cold_end + 1]
    require(all(0 <= row["texture_upload_ns"] <= row["texture_ns"] for row in cold),
            "Nested upload timing exceeded the parent cold texture timing")
    require(all(row["texture_upload_count"] == row["texture_count"] for row in cold),
            "Expected one nested GPU upload per top-level cold texture load")
    resource = cold_resources(cold)
    require(resource["stages"]["directory_install"]["calls"] == MODELS, "Did not see all cold directory installations")
    require(resource["stages"]["texture"]["calls"] >= MODELS, "Did not see all cold texture loads")
    if args.crowd_texture_size > 256:
        large = resource["large_texture_counts"]
        require(large["texture_large_upload_count"] == MODELS, f"Expected {MODELS} cold large uploads: {large}")
        if args.crowd_expect_worker_textures:
            require(all(row["texture_large_upload_count"] == row["texture_large_worker_count"]
                        and row["texture_large_sync_count"] == 0 for row in frames),
                    f"Not every large upload used a worker-decoded image (cold counts: {large})")
    native_builds = resource["stages"]["native_cache"]["calls"]
    require(native_builds >= MODELS if args.native else native_builds == 0,
            f"Unexpected cold render-thread native cache count: {native_builds}")
    output = {"mode": args.crowd_bench, "renderer": (signals / "renderer-ViewerA").read_text(),
              "warm_ordinary_maid_frames": int((signals / "crowd-bench-warmed").read_text()),
              "subjects": BODIES, "models": MODELS, "texture_size": args.crowd_texture_size,
              "mesh_details_per_strand": args.crowd_mesh_details,
              "first_body_frame": frames[first_body]["frame"],
              "first_all_bodies_frame": frames[cold_end]["frame"], "first_all_target_meshes_frame": ready,
              "camera_reveal_frame": frames[reveal]["frame"],
              "reveal_to_all_bodies_ms": round(sum(row["interval_ns"] for row in cold) / 1e6, 3),
              "first_to_all_bodies_ms": round(sum(row["interval_ns"] for row in frames[first_body + 1:cold_end + 1]) / 1e6, 3),
              "cold": frame_summary(cold), "cold_resources": resource, "steady": frame_summary(steady),
              "steady_pose_samples_per_frame": sum(row["pose_samples"] for row in steady) / STEADY_FRAMES,
              "steady_near_pose_samples_per_frame": near_pose_samples / STEADY_FRAMES,
              "steady_reduced_pose_bodies_per_frame": expected_animation,
              "steady_far_pose_samples_per_second": round(far_pose_samples / (sum(row["interval_ns"] for row in steady) / 1e9), 2),
              "steady_mesh_vertices_per_frame": sum(row["mesh_vertices"] for row in steady) / STEADY_FRAMES,
              "steady_reduced_bodies_per_frame": expected_reduced}
    if args.crowd_test_worker_retry:
        failure = signals / "crowd-worker-retry"
        require(failure.is_file(), "Did not exercise a background texture decode failure")
        output["worker_retry"] = failure.read_text(encoding="utf-8")
    if args.crowd_verify_motion:
        observations = {key: sum(row[key] for row in steady) for key in (
            "timeline_on_reuse", "moving_pose", "changed_on_reuse", "bone_checks", "bone_misses",
            "read_checks", "read_misses", "seat_checks", "seat_misses", "seat_offset_changes",
            "rider_checks", "rider_misses", "rider_offset_changes")}
        require(observations["bone_checks"] > 8 and observations["bone_misses"] == 0,
                f"Unsafe bone expression did not retain full sampling and writes: {observations}")
        require(observations["read_checks"] > 8 and observations["read_misses"] == 0,
                f"Pose-reading timeline did not retain full sampling: {observations}")
        require(observations["seat_checks"] > 8 and observations["seat_misses"] == 0
                and observations["seat_offset_changes"] > 1, f"Seated model did not preserve fresh root correction: {observations}")
        require(observations["rider_checks"] > 8 and observations["rider_misses"] == 0
                and observations["rider_offset_changes"] > 1, f"Mounted model did not preserve fresh root correction: {observations}")
        require(observations["moving_pose"] > 1 and observations["changed_on_reuse"] == 0,
                f"Submitted pose did not move only when sampled: {observations}")
        if args.crowd_bench in ("both", "animation"):
            require(observations["timeline_on_reuse"] > 0, f"No timeline events advanced during pose reuse: {observations}")
        output["motion"] = observations
    (work / "crowd-report.json").write_text(json.dumps(output, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(output), flush=True)
    if args.crowd_verify_policy:
        run_live_policy(args, work, signals, watch, marker, wait_for)


def run_live_policy(args, work, signals, watch, marker, wait_for):
    phases = (
        ("none", False, False), ("crowd-animation", True, False), ("crowd-high", False, False),
        ("distance-geometry", False, True), ("distance-high", False, False),
        ("or-distance", True, True), ("or-crowd", True, True), ("master-off", False, False),
        ("fps-threshold-low", False, False), ("fps-ready", False, False),
        ("fps-slow", True, True), ("fps-recover", False, False),
    )
    results = {}
    for phase, animation, geometry in phases:
        data = signals / f"crowd-policy-{phase}.csv"
        marker(signals, "crowd-policy-next", phase)
        wait_for(f"live crowd policy: {phase}", data.is_file, watch, args.timeout)
        with data.open(newline="", encoding="utf-8") as handle:
            rows = [{key: int(value) for key, value in row.items()} for row in csv.DictReader(handle)]
        require(len(rows) >= 46, f"Short live capture: {phase}")
        require(all(row["near_bodies"] == 1 and row["far_bodies"] == BODIES - 1 for row in rows),
                f"Subjects changed during {phase}")
        require(all(row["near_reduced_bodies"] == 0 and row["near_reduced_pose_bodies"] == 0 for row in rows)
                and any(row["near_pose_samples"] == 1 for row in rows), f"Near protection failed during {phase}")
        expected_mesh = BODIES - 1 if geometry else 0
        expected_animation = BODIES - 1 if animation else 0
        tail = rows[-20:]
        require(all(row["reduced_bodies"] == expected_mesh for row in tail),
                f"{phase} selected unexpected meshes: {sorted({row['reduced_bodies'] for row in tail})}")
        poses = [row["pose_samples"] for row in tail]
        require(all(row["reduced_pose_bodies"] == expected_animation for row in tail) and sum(poses) > 0,
                f"{phase} selected unexpected animation detail")
        result = {"frames": len(rows), "steady_reduced_bodies": expected_mesh,
                  "steady_reduced_pose_bodies": expected_animation, "steady_poses_per_frame": sum(poses) / len(poses)}
        if phase in ("none", "crowd-high", "distance-geometry", "distance-high", "or-distance", "master-off"):
            require(rows[0]["reduced_bodies"] == expected_mesh, f"{phase}: geometry did not react in the first captured frame")
            require(rows[0]["reduced_pose_bodies"] == expected_animation, f"{phase}: wrong animation tier on first frame")
            if phase in ("none", "crowd-high", "master-off"):
                require(rows[0]["pose_samples"] - rows[0]["near_pose_samples"] == BODIES - 1,
                        f"{phase}: leaving animation LOD did not refresh all far poses in the first frame")
        if phase in ("fps-threshold-low", "fps-slow"):
            seconds = sum(row["interval_ns"] for row in tail) / 1e9
            paced_fps = len(tail) / seconds
            require(10 < paced_fps < 28, f"{phase}: pacing must be between both thresholds: {paced_fps:.1f} fps")
            result["paced_fps"] = round(paced_fps, 2)
        if phase in ("fps-slow", "fps-recover"):
            first = next((i for i, row in enumerate(rows) if row["reduced_bodies"] == expected_mesh), None)
            require(first is not None and first > 0 and all(row["reduced_bodies"] == expected_mesh for row in rows[first:]),
                    f"{phase} had no delayed, stable transition")
            require(all(row["reduced_pose_bodies"] == BODIES - 1 - expected_animation for row in rows[:first])
                    and all(row["reduced_pose_bodies"] == expected_animation for row in rows[first:]),
                    "Animation and geometry FPS transitions did not coincide")
            if phase == "fps-recover":
                require(rows[first]["pose_samples"] - rows[first]["near_pose_samples"] == BODIES - 1,
                        "Full poses did not return with geometry on FPS recovery")
            result["transition_ms"] = round(sum(row["interval_ns"] for row in rows[1:first + 1]) / 1e6, 3)
            require(result["transition_ms"] >= 500, f"{phase} switched without hysteresis: {result}")
        results[phase] = result
    (work / "crowd-policy-report.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    print("Live crowd policy: " + json.dumps(results), flush=True)
