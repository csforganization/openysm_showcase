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
    public static final int COLD_TEXTURE = 0;
    private static final int COLD_TEXTURE_UPLOAD = 3;
    private static final int COLD_STAGES = 4;
    private static final int EXTENDED_MAX_FRAMES = 5_400;
    private static final int EXTENDED_COMPLETE_FRAMES = 160;
    private static final int TEXTURE_SIZE = Integer.getInteger("showcase.test.crowdTextureSize", 256);
    public static final boolean REAL_MODELS = Boolean.getBoolean("showcase.test.crowdReal");
    private static final boolean EXTENDED = REAL_MODELS || TEXTURE_SIZE > 256
            || Integer.getInteger("showcase.test.crowdMeshDetails", 8) > 8;
    private static final int EXPECTED_REDUCED_BODIES = Boolean.getBoolean("showcase.test.crowdReducedGeometry")
            ? TRACKED_MAIDS - 2 : 0;
    private static final double NEAR_DISTANCE_SQUARED = 64.0;
    private static final boolean VIEWER = "ViewerA".equals(System.getProperty("showcase.test.role"));
    private static final boolean TEST_WORKER_RETRY = Boolean.getBoolean("showcase.test.crowdWorkerRetry");
    private static boolean injectedWorkerFailure; // only read and written on the single texture worker

    private static int pollFrame;
    private static int warmFrames;
    private static boolean warmMaidThisFrame;
    private static boolean cameraHidden;
    private static boolean finished;
    private static final CrowdPolicyReplay POLICY = CrowdPolicyReplay.ENABLED && VIEWER ? new CrowdPolicyReplay() : null;
    private static Capture capture;
    private static Capture activeFrame;

    private CrowdBenchProbe() {}

    public static boolean failFirstWorkerDecode() {
        if (!VIEWER || !TEST_WORKER_RETRY || injectedWorkerFailure) return false;
        injectedWorkerFailure = true;
        Signals.write("crowd-worker-retry", "one worker decode failed before upload");
        return true;
    }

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
        int limit = EXTENDED ? EXTENDED_MAX_FRAMES : FRAME_COUNT;
        activeFrame = capture = new Capture(limit, "crowd-bench-frames", Boolean.getBoolean("showcase.test.crowdMotion"));
        Signals.write("crowd-bench-started", Integer.toString(limit));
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
        if (current.length == EXTENDED_MAX_FRAMES) {
            boolean ready = current.nearBodies[index] == 1 && current.farBodies[index] == TRACKED_MAIDS - 2
                    && current.reducedBodies[index] == EXPECTED_REDUCED_BODIES && current.nearReducedBodies[index] == 0;
            current.readyFrames = ready ? current.readyFrames + 1 : 0;
        }
        if (current.frame == current.length || current.readyFrames == EXTENDED_COMPLETE_FRAMES) {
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

    public static boolean isLargeTexture(int width, int height) {
        return TEXTURE_SIZE > 256 && width == TEXTURE_SIZE && height == TEXTURE_SIZE;
    }

    public static void coldTextureUpload(long nanos, boolean large, boolean synchronous, boolean worker) {
        var current = capture;
        if (current == null) return;
        coldStage(COLD_TEXTURE_UPLOAD, nanos);
        if (large) {
            int index = current.frame;
            current.largeUploads[index]++;
            if (synchronous) current.largeSync[index]++;
            else if (worker) current.largeWorker[index]++;
        }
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

    public static void poseTier(double distanceSquared, boolean reduced) {
        var current = activeFrame;
        if (current != null && reduced) {
            current.reducedPoses[current.frame]++;
            if (distanceSquared < NEAR_DISTANCE_SQUARED) current.nearReducedPoses[current.frame]++;
        }
    }

    public static void poseSample(double distanceSquared) {
        var current = activeFrame;
        if (current != null) {
            current.poseSamples[current.frame]++;
            if (distanceSquared < NEAR_DISTANCE_SQUARED) current.nearPoseSamples[current.frame]++;
        }
    }

    public static void animation(long elapsed) {
        var current = activeFrame;
        if (current != null) current.maidAnimation[current.frame] += elapsed;
    }

    public static void draw(GeoModel mesh, boolean nativeDraw) {
        draw(mesh, nativeDraw, 0L);
    }

    public static void draw(GeoModel mesh, boolean nativeDraw, long elapsed) {
        var current = activeFrame;
        if (current != null && current.meshVertexCounts.containsKey(mesh)) {
            (nativeDraw ? current.nativeDraws : current.javaDraws)[current.frame]++;
            current.maidDraw[current.frame] += elapsed;
        }
    }

    private static final class Capture {
        final long[] intervals;
        final int[] nearBodies, farBodies, reducedBodies, nearReducedBodies;
        final long[] meshVertices, maidAnimation, maidDraw;
        final int[] poseSamples, nearPoseSamples, reducedPoses, nearReducedPoses, nativeDraws, javaDraws;
        final int[][] coldCounts;
        final long[][] coldNanos;
        final int[] largeUploads, largeSync, largeWorker;
        final CrowdBenchMotion motion;
        final Reference2LongOpenHashMap<GeoModel> meshVertexCounts = new Reference2LongOpenHashMap<>(32);
        final int length;
        final String filename;
        int frame;
        int readyFrames;
        int revealFrame = -1;
        long previousEnd;

        Capture(int length, String filename, boolean motion) {
            if (length < 1 || length > EXTENDED_MAX_FRAMES) throw new IllegalArgumentException("Invalid capture length " + length);
            this.length = length;
            this.filename = filename;
            intervals = new long[length];
            nearBodies = new int[length];
            farBodies = new int[length];
            reducedBodies = new int[length];
            nearReducedBodies = new int[length];
            meshVertices = new long[length];
            maidAnimation = new long[length];
            maidDraw = new long[length];
            poseSamples = new int[length];
            nearPoseSamples = new int[length];
            reducedPoses = new int[length];
            nearReducedPoses = new int[length];
            nativeDraws = new int[length];
            javaDraws = new int[length];
            coldCounts = new int[COLD_STAGES][length];
            coldNanos = new long[COLD_STAGES][length];
            largeUploads = new int[length];
            largeSync = new int[length];
            largeWorker = new int[length];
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
            var csv = new StringBuilder(frame * 110);
            csv.append("frame,interval_ns,near_bodies,far_bodies,reduced_bodies,mesh_vertices,pose_samples,near_reduced_bodies,native_draws,java_draws,near_pose_samples")
                    .append(",revealed,texture_count,texture_ns,native_cache_count,native_cache_ns,directory_install_count,directory_install_ns")
                    .append(",texture_upload_count,texture_upload_ns,reduced_pose_bodies,near_reduced_pose_bodies")
                    .append(",texture_large_upload_count,texture_large_sync_count,texture_large_worker_count");
            if (REAL_MODELS) csv.append(",maid_animation_ns,maid_draw_ns");
            if (motion != null) csv.append(CrowdBenchMotion.COLUMNS);
            csv.append('\n');
            for (int i = 0; i < frame; i++) {
                csv.append(i + 1).append(',').append(intervals[i]).append(',')
                        .append(nearBodies[i]).append(',').append(farBodies[i]).append(',').append(reducedBodies[i]).append(',')
                        .append(meshVertices[i]).append(',').append(poseSamples[i]).append(',')
                        .append(nearReducedBodies[i]).append(',').append(nativeDraws[i]).append(',')
                        .append(javaDraws[i]).append(',').append(nearPoseSamples[i])
                        .append(',').append(revealFrame >= 0 && i >= revealFrame ? 1 : 0);
                for (int stage = 0; stage < COLD_STAGES; stage++) {
                    csv.append(',').append(coldCounts[stage][i]).append(',').append(coldNanos[stage][i]);
                }
                csv.append(',').append(reducedPoses[i]).append(',').append(nearReducedPoses[i])
                        .append(',').append(largeUploads[i]).append(',').append(largeSync[i]).append(',').append(largeWorker[i]);
                if (REAL_MODELS) csv.append(',').append(maidAnimation[i]).append(',').append(maidDraw[i]);
                if (motion != null) motion.append(csv, i);
                csv.append('\n');
            }
            return csv.toString();
        }
    }
}
