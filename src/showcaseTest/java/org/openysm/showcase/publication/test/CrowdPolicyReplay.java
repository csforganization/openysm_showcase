package org.openysm.showcase.publication.test;

import java.util.concurrent.locks.LockSupport;
import org.openysm.showcase.config.GeneralConfig;

/** Test-only commands for a live world; neither config persistence nor the production FPS clock is intercepted. */
final class CrowdPolicyReplay {
    static final boolean ENABLED = Boolean.getBoolean("showcase.test.crowdPolicy");
    private static final long SLOW_FRAME_NANOS = 55_000_000L;
    private String phase = "";
    private boolean throttle;

    int nextCapture() {
        String requested = Signals.read("crowd-policy-next");
        if (requested.isEmpty() || requested.equals(phase)) return 0;
        phase = requested;
        throttle = phase.equals("fps-slow") || phase.equals("fps-threshold-low");
        switch (phase) {
            case "none" -> config(true, true, true, 0, 0, 0);
            case "crowd-animation" -> config(true, true, false, 8, 0, 0);
            case "crowd-high" -> config(true, true, true, 128, 0, 0);
            case "distance-geometry" -> config(true, false, true, 0, 10, 0);
            case "distance-high" -> config(true, true, true, 0, 32, 0);
            case "or-distance" -> config(true, true, true, 128, 10, 0);
            case "or-crowd" -> config(true, true, true, 8, 32, 0);
            case "master-off" -> config(false, true, true, 8, 10, 0);
            case "real-off-a", "real-off-b" -> config(false, true, true, 8, 0, 0);
            case "real-animation" -> config(true, true, false, 8, 0, 0);
            case "real-geometry" -> config(true, false, true, 8, 0, 0);
            case "real-both" -> config(true, true, true, 8, 0, 0);
            case "fps-threshold-low" -> config(true, true, true, 0, 0, 10);
            case "fps-ready" -> config(true, true, true, 0, 0, 28);
            case "fps-slow", "fps-recover" -> { /* Change only cadence, keeping the established FPS history. */ }
            default -> throw new IllegalArgumentException("Unexpected crowd policy phase: " + phase);
        }
        return switch (phase) {
            case "fps-ready" -> 120;
            case "fps-slow", "fps-threshold-low" -> 55;
            case "fps-recover", "real-off-a", "real-animation", "real-geometry", "real-both", "real-off-b" -> 360;
            default -> 46;
        };
    }

    void paceFrame() {
        if (!throttle) return;
        long start = System.nanoTime();
        for (long left = SLOW_FRAME_NANOS; left > 0; left = SLOW_FRAME_NANOS - (System.nanoTime() - start)) {
            LockSupport.parkNanos(left);
        }
    }

    String filename() {
        return "crowd-policy-" + phase + ".csv";
    }

    private static void config(boolean master, boolean animation, boolean geometry, int crowd, int distance, int fps) {
        GeneralConfig.LOD_OPTIMIZATION.set(master);
        GeneralConfig.LOD_ANIMATION.set(animation);
        GeneralConfig.LOD_GEOMETRY.set(geometry);
        GeneralConfig.LOD_CROWD_TRIGGER.set(crowd > 0);
        GeneralConfig.LOD_DISTANCE_TRIGGER.set(distance > 0);
        GeneralConfig.LOD_FPS_TRIGGER.set(fps > 0);
        if (crowd > 0) GeneralConfig.LOD_CROWD_COUNT.set(crowd);
        if (distance > 0) GeneralConfig.LOD_DISTANCE_BLOCKS.set(distance);
        if (fps > 0) GeneralConfig.LOD_MIN_FPS.set(fps);
    }
}
