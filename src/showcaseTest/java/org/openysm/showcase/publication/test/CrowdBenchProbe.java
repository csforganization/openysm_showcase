package org.openysm.showcase.publication.test;

import it.unimi.dsi.fastutil.objects.Reference2LongOpenHashMap;
import net.minecraft.client.Minecraft;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

/** One render-thread capture per ViewerA process, including the cold frames before any body is submitted. */
public final class CrowdBenchProbe {
    private static final int FRAME_COUNT = 240;
    private static final double NEAR_DISTANCE_SQUARED = 64.0;
    private static final boolean VIEWER = "ViewerA".equals(System.getProperty("showcase.test.role"));

    private static int pollFrame;
    private static boolean finished;
    private static Capture capture;
    private static Capture activeFrame;

    private CrowdBenchProbe() {}

    public static void beginFrame() {
        if (!VIEWER || finished) return;
        if (capture != null) {
            activeFrame = capture;
            return;
        }
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || client.level == null || client.getConnection() == null) return;
        if ((pollFrame++ & 7) != 0 || client.gui.screen() != null) return;
        // Wait for the coordinator's camera teleport, not just an established play connection.
        if (Math.abs(player.getX()) > 0.2 || Math.abs(player.getY() - 81.0) > 0.3 || Math.abs(player.getZ()) > 0.2) return;
        if (!Signals.has("crowd-bench-arm")) return; // Arm is a presence marker; its contents do not matter.
        activeFrame = capture = new Capture();
        Signals.write("crowd-bench-started", Integer.toString(FRAME_COUNT));
    }

    public static void endFrame() {
        var current = activeFrame;
        if (current == null) return;
        long now = System.nanoTime();
        activeFrame = null;
        int index = current.frame++;
        // End-to-end render cadence, assigned to the frame just completed; first row has no preceding sample.
        current.intervals[index] = index == 0 ? 0 : now - current.previousEnd;
        current.previousEnd = now;
        if (current.frame == FRAME_COUNT) {
            finished = true;
            capture = null;
            Signals.write("crowd-bench-frames", current.csv());
        }
    }

    public static boolean isMeasuring() {
        return activeFrame != null;
    }

    public static void submittedBody(double distanceSquared, GeoModel original, GeoModel selected) {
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
    }

    public static void poseSample() {
        var current = activeFrame;
        if (current != null) current.poseSamples[current.frame]++;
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
        final int[] nativeDraws = new int[FRAME_COUNT];
        final int[] javaDraws = new int[FRAME_COUNT];
        final Reference2LongOpenHashMap<GeoModel> meshVertexCounts = new Reference2LongOpenHashMap<>(32);
        int frame;
        long previousEnd;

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
            var csv = new StringBuilder(FRAME_COUNT * 48);
            csv.append("frame,interval_ns,near_bodies,far_bodies,reduced_bodies,mesh_vertices,pose_samples,near_reduced_bodies,native_draws,java_draws\n");
            for (int i = 0; i < FRAME_COUNT; i++) {
                csv.append(i + 1).append(',').append(intervals[i]).append(',')
                        .append(nearBodies[i]).append(',').append(farBodies[i]).append(',').append(reducedBodies[i]).append(',')
                        .append(meshVertices[i]).append(',').append(poseSamples[i]).append(',')
                        .append(nearReducedBodies[i]).append(',').append(nativeDraws[i]).append(',')
                        .append(javaDraws[i]).append('\n');
            }
            return csv.toString();
        }
    }
}
