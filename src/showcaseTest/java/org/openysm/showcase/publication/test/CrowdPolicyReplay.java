package org.openysm.showcase.publication.test;

import java.util.concurrent.locks.LockSupport;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.LodStrength;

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
            case "none" -> config(true, 0, 0, 0);
            case "crowd-geometry" -> config(true, 8, 0, 0);
            case "real-quality", "real-low", "real-medium", "real-high", "real-extreme" -> {
                config(true, 2, 0, 0); // 24 bodies saturate every ceiling, including near the camera.
                GeneralConfig.LOD_STRENGTH.set(LodStrength.valueOf(phase.substring(5).toUpperCase(java.util.Locale.ROOT)));
            }
            case "crowd-high" -> config(true, 128, 0, 0);
            case "distance-geometry" -> config(true, 0, 10, 0);
            case "distance-high" -> config(true, 0, 32, 0);
            case "or-distance" -> config(true, 128, 10, 0);
            case "or-crowd" -> config(true, 8, 32, 0);
            case "master-off" -> config(false, 8, 10, 0);
            case "real-off-a", "real-off-b" -> config(false, 8, 0, 0);
            case "fps-threshold-low" -> config(true, 0, 0, 10);
            case "fps-ready" -> config(true, 0, 32, 28); // Every body is closer than 32 blocks; FPS must still win.
            case "fps-slow", "fps-recover" -> { /* Change only cadence, keeping the established FPS history. */ }
            default -> throw new IllegalArgumentException("Unexpected crowd policy phase: " + phase);
        }
        return switch (phase) {
            case "fps-ready" -> 120;
            case "fps-slow", "fps-threshold-low" -> 55;
            case "fps-recover", "real-off-a", "real-quality", "real-low", "real-medium", "real-high", "real-extreme", "real-off-b" -> 360;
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

    private static void config(boolean master, int crowd, int distance, int fps) {
        GeneralConfig.LOD_OPTIMIZATION.set(master);
        GeneralConfig.LOD_STRENGTH.set(LodStrength.QUALITY);
        GeneralConfig.LOD_CROWD_TRIGGER.set(crowd > 0);
        GeneralConfig.LOD_DISTANCE_TRIGGER.set(distance > 0);
        GeneralConfig.LOD_FPS_TRIGGER.set(fps > 0);
        if (crowd > 0) GeneralConfig.LOD_CROWD_COUNT.set(crowd);
        if (distance > 0) GeneralConfig.LOD_DISTANCE_BLOCKS.set(distance);
        if (fps > 0) GeneralConfig.LOD_MIN_FPS.set(fps);
    }
}
