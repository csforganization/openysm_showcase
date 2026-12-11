package org.openysm.showcase.publication.test;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import net.minecraft.client.Minecraft;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

/** One render-thread capture per ViewerA process, including the cold frames before any body is submitted. */
public final class CrowdBenchProbe {
    private static final int FRAME_COUNT = 360;
    private static final int PREWARM_FRAMES = 40;
    private static final int TRACKED_MAIDS = 25; // one ordinary prewarm and 24 cold custom looks
    private static final int COLD_STAGES = 3;
    private static final double NEAR_DISTANCE_SQUARED = 64.0;
    private static final boolean VIEWER = "ViewerA".equals(System.getProperty("showcase.test.role"));

    private static int pollFrame;
    private static int warmFrames;
    private static boolean warmMaidThisFrame;
    private static boolean cameraHidden;
    private static boolean finished;
    private static final CrowdPolicyReplay POLICY = CrowdPolicyReplay.ENABLED && VIEWER ? new CrowdPolicyReplay() : null;
    private static Capture capture;
    private static Capture activeFrame;

    private CrowdBenchProbe() {}

    public static void beginFrame() {
        if (!VIEWER) return;
        if (finished) {
            if (POLICY == null) return;
            if (capture == null && (pollFrame++ & 7) == 0) {
                int length = POLICY.nextCapture();
                if (length > 0) capture = new Capture(length, POLICY.filename(), false);
            }
            POLICY.paceFrame();
            activeFrame = capture;
            return;
        }
        var client = Minecraft.getInstance();
        var player = client.player;
        if (capture != null) {
            activeFrame = capture;
            if (capture.revealFrame == -1 && player != null && Math.abs(player.getYRot()) < 1.0f) {
                capture.revealFrame = capture.frame;
            }
            return;
        }
        if (player == null || client.level == null || client.getConnection() == null) return;
        if ((pollFrame++ & 7) != 0 || client.gui.screen() != null) return;
        // Wait for the coordinator's camera teleport, not just an established play connection.
        if (Math.abs(player.getX()) > 0.2 || Math.abs(player.getY() - 81.0) > 0.3 || Math.abs(player.getZ()) > 0.2) return;
        if (Math.abs(player.getYRot()) < 179.0f) return;
        if (!cameraHidden) {
            cameraHidden = true;
            Signals.write("crowd-bench-hidden", "1");
        }
        if (!Signals.has("crowd-bench-arm")) return;
        int maids = 0;
        for (var entity : client.level.entitiesForRendering()) if (entity instanceof EntityMaid) maids++;
        if (maids != TRACKED_MAIDS) return;
        activeFrame = capture = new Capture(FRAME_COUNT, "crowd-bench-frames", Boolean.getBoolean("showcase.test.crowdMotion"));
        Signals.write("crowd-bench-started", Integer.toString(FRAME_COUNT));
    }

    public static void endFrame() {
        var current = activeFrame;
        if (current == null) {
            if (warmFrames < PREWARM_FRAMES) {
                warmFrames = warmMaidThisFrame ? warmFrames + 1 : 0;
                if (warmFrames == PREWARM_FRAMES) Signals.write("crowd-bench-warmed", Integer.toString(warmFrames));
            }
            warmMaidThisFrame = false;
            return;
        }
        long now = System.nanoTime();
        activeFrame = null;
        int index = current.frame++;
        // End-to-end render cadence, assigned to the frame just completed; first row has no preceding sample.
        current.intervals[index] = index == 0 ? 0 : now - current.previousEnd;
        current.previousEnd = now;
        if (current.frame == current.length) {
            finished = true;
            capture = null;
            Signals.write(current.filename, current.csv());
        }
    }

    public static void warmMaidSubmitted() {
        if (VIEWER && warmFrames < PREWARM_FRAMES) warmMaidThisFrame = true;
    }

    public static boolean isMeasuring() {
        return activeFrame != null;
    }

    public static boolean isCapturing() {
        return capture != null;
    }

    public static void coldStage(int stage, long nanos) {
        var current = capture;
        if (current == null) return;
        // Publications can happen in Minecraft's tasks between renders. Assign them to the
        // same following interval as the cost they contribute; all callers here are render-thread only.
        current.coldCounts[stage][current.frame]++;
        current.coldNanos[stage][current.frame] += nanos;
    }

    public static void evaluated(ShowcaseMaidAnimatable maid, AnimationContext<?> context, boolean tick, boolean sampled) {
        var current = activeFrame;
        if (current != null && current.motion != null) current.motion.evaluated(current.frame, maid, context, tick, sampled);
    }

    public static void submittedBody(int id, double distanceSquared, GeoModel original, GeoModel selected, float[] transform,
                                     float rootOffset) {
        var current = activeFrame;
        if (current == null) return;
        int index = current.frame;
        boolean near = distanceSquared < NEAR_DISTANCE_SQUARED;
        if (near) current.nearBodies[index]++;
        else current.farBodies[index]++;
        if (selected != original) {
            current.reducedBodies[index]++;
            if (near) current.nearReducedBodies[index]++;
        }
        current.meshVertices[index] += current.submittedMeshVertices(selected);
        if (current.motion != null) current.motion.submitted(index, id, selected, transform, rootOffset);
    }

    public static void poseSample(double distanceSquared) {
        var current = activeFrame;
        if (current != null) {
            current.poseSamples[current.frame]++;
            if (distanceSquared < NEAR_DISTANCE_SQUARED) current.nearPoseSamples[current.frame]++;
        }
    }

    public static void draw(GeoModel mesh, boolean nativeDraw) {
        var current = activeFrame;
        if (current != null && current.meshVertexCounts.containsKey(mesh)) {
            (nativeDraw ? current.nativeDraws : current.javaDraws)[current.frame]++;
        }
    }

    private static final class Capture {
        final long[] intervals = new long[FRAME_COUNT];
        final int[] nearBodies = new int[FRAME_COUNT];
        final int[] farBodies = new int[FRAME_COUNT];
        final int[] reducedBodies = new int[FRAME_COUNT];
        final int[] nearReducedBodies = new int[FRAME_COUNT];
        final long[] meshVertices = new long[FRAME_COUNT];
        final int[] poseSamples = new int[FRAME_COUNT];
        final int[] nearPoseSamples = new int[FRAME_COUNT];
        final int[][] coldCounts = new int[COLD_STAGES][FRAME_COUNT];
        final long[][] coldNanos = new long[COLD_STAGES][FRAME_COUNT];
        final int[] nativeDraws = new int[FRAME_COUNT];
        final int[] javaDraws = new int[FRAME_COUNT];
        final CrowdBenchMotion motion;
        final Reference2LongOpenHashMap<GeoModel> meshVertexCounts = new Reference2LongOpenHashMap<>(32);
        final int length;
        final String filename;
        int frame;
        int revealFrame = -1;
        long previousEnd;

        Capture(int length, String filename, boolean motion) {
            if (length < 1 || length > FRAME_COUNT) throw new IllegalArgumentException("Invalid capture length " + length);
            this.length = length;
            this.filename = filename;
            this.motion = motion ? new CrowdBenchMotion(length) : null;
        }

        long submittedMeshVertices(GeoModel mesh) {
            long cached = meshVertexCounts.getOrDefault(mesh, -1L);
            if (cached >= 0) return cached;
            // Count selected mesh vertices once per identity, not draws or GPU output. The fixture never hides bones.
            long vertices = 0;
            var bones = mesh.bakedBones();
            for (int b = 0; b < bones.size(); b++) {
                var cubes = bones.get(b).cubes;
                for (int c = 0; c < cubes.size(); c++) vertices += 4L * cubes.get(c).quads.size();
            }
            meshVertexCounts.put(mesh, vertices);
            return vertices;
        }

        String csv() {
            var csv = new StringBuilder(length * 100);
            csv.append("frame,interval_ns,near_bodies,far_bodies,reduced_bodies,mesh_vertices,pose_samples,near_reduced_bodies,native_draws,java_draws,near_pose_samples")
                    .append(",revealed,texture_count,texture_ns,native_cache_count,native_cache_ns,directory_install_count,directory_install_ns");
            if (motion != null) csv.append(CrowdBenchMotion.COLUMNS);
            csv.append('\n');
            for (int i = 0; i < length; i++) {
                csv.append(i + 1).append(',').append(intervals[i]).append(',')
                        .append(nearBodies[i]).append(',').append(farBodies[i]).append(',').append(reducedBodies[i]).append(',')
                        .append(meshVertices[i]).append(',').append(poseSamples[i]).append(',')
                        .append(nearReducedBodies[i]).append(',').append(nativeDraws[i]).append(',')
                        .append(javaDraws[i]).append(',').append(nearPoseSamples[i])
                        .append(',').append(revealFrame >= 0 && i >= revealFrame ? 1 : 0);
                for (int stage = 0; stage < COLD_STAGES; stage++) {
                    csv.append(',').append(coldCounts[stage][i]).append(',').append(coldNanos[stage][i]);
                }
                if (motion != null) motion.append(csv, i);
                csv.append('\n');
            }
            return csv.toString();
        }
    }
}
