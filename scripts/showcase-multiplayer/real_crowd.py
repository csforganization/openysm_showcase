"""Fixed-camera replay of selected, existing public LOOK bodies in a throwaway world."""
import hashlib
import json
import statistics
import uuid

from crowd_bench import BODIES, MODELS, capture_reveal, configure_client, frame_summary, read_frames
from scenario import require

PHASES = ("real-off-a", "real-quality", "real-low", "real-medium", "real-high", "real-extreme", "real-off-b")
STEADY = 120


def stage_real(server, client, model_records):
    records = server / "world/openysm_showcase_server/saved-looks"
    records.mkdir(parents=True)
    looks = []
    hashes = set()
    for path in model_records:
        require(path.is_file() and not path.is_symlink(), "Expected a regular saved maid LOOK record")
        source = json.loads(path.read_text(encoding="utf-8"))
        require(source.get("maidMode") == "PUBLIC" and "maidDeath" not in source, "Expected a live Public maid look")
        body = source["body"]
        key = uuid.UUID(source["blob"])
        blob = path.with_name(f"{key}.look")
        require(blob.is_file() and not blob.is_symlink(), "Expected a regular stored LOOK body")
        require(blob.stat().st_size == body["packedBytes"] and 8 < body["packedBytes"] <= (32 << 20), "Invalid LOOK size")
        with blob.open("rb") as handle:
            digest = hashlib.file_digest(handle, "sha256").hexdigest()
        require(digest == body["sha256"] and digest not in hashes, "LOOK mismatch or duplicate model")
        hashes.add(digest)
        # These are the same validated package bytes, but no existing owner, UUID, world or playback state is copied.
        (records / f"{key}.look").write_bytes(blob.read_bytes())
        looks.append({"model": f"crowd-real-{len(looks) + 1}", "texture": source["texture"], "blob": str(key),
                      "body": body, "maidMode": "PUBLIC"})
    require(len(looks) == MODELS, f"Expected exactly {MODELS} distinct published models")
    subjects = [uuid.uuid5(uuid.NAMESPACE_OID, f"openysm-showcase-crowd-{i}") for i in range(BODIES)]
    for index, subject in enumerate(subjects):
        (records / f"maid-{subject}.json").write_text(json.dumps(looks[index % MODELS]), encoding="utf-8")
    configure_client(client, "off")
    return subjects


def run_real(args, work, signals, watch, marker, wait_for, subjects):
    initial = capture_reveal(args, signals, watch, marker, wait_for, subjects)
    require(len(initial) >= STEADY and complete(initial[-STEADY:]),
            "Real models did not finish loading; cannot compare steady frames")
    phases = {}
    for phase in PHASES:
        data = signals / f"crowd-policy-{phase}.csv"
        marker(signals, "crowd-policy-next", phase)
        wait_for(phase, data.is_file, watch, args.timeout)
        frames = read_frames(data)[-STEADY:]
        require(len(frames) == STEADY and complete(frames), f"The fixed crowd was not drawn in {phase}")
        active, inactive = ("native_draws", "java_draws") if args.native else ("java_draws", "native_draws")
        require(all(f[active] >= BODIES and f[inactive] == 0 for f in frames), f"Different draw backend in {phase}")
        if phase.startswith("real-off"):
            require(all(f["reduced_bodies"] == 0 for f in frames), f"Geometry leaked out of its control phase: {phase}")
        require(all(f["maid_animation_ns"] > 0 and f["maid_draw_ns"] > 0 for f in frames), "Missing timing probes")
        median = lambda field: statistics.median(f[field] for f in frames)
        phases[phase] = {
            "frame": frame_summary(frames),
            "maid_animation_ms": round(median("maid_animation_ns") / 1e6, 3),
            "maid_draw_ms": round(median("maid_draw_ns") / 1e6, 3),
            **{name: median(name) for name in ("mesh_vertices", "pose_samples", "reduced_bodies")},
        }
    require(phases["real-off-a"]["mesh_vertices"] == phases["real-off-b"]["mesh_vertices"],
            "Full-detail baseline changed; the two windows are not comparable")
    vertices = [phases[stage]["mesh_vertices"] for stage in PHASES[:-1]]
    require(vertices == sorted(vertices, reverse=True) and vertices[-1] > 0,
            f"Non-monotonic mesh counts: {vertices}")
    output = {"subjects": BODIES, "distinct_models": MODELS, "window_frames": STEADY, "backend": active,
              "phase_order": list(phases), "phases": phases}
    (work / "crowd-report.json").write_text(json.dumps(output, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(output), flush=True)


def complete(frames):
    return all(f["near_bodies"] == 1 and f["far_bodies"] == BODIES - 1 for f in frames)
