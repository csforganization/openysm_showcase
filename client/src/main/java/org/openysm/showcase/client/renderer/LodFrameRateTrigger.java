package org.openysm.showcase.client.renderer;

/** A render-thread FPS trigger, with independent entry and recovery windows. */
final class LodFrameRateTrigger {
    private static final long WINDOW_NANOS = 500_000_000L;
    private static final long DISCONTINUITY_NANOS = 1_000_000_000L;
    private static final int ENTER_WINDOWS = 2;
    private static final int EXIT_WINDOWS = 3;

    private int configuredFps;
    private int fpsCap;
    private boolean hasPrevious;
    private long previous;
    private long windowNanos;
    private int frames;
    private int consecutive;
    private boolean slow;

    boolean sample(long now, int targetFps, int capFps) {
        if (targetFps <= 0) {
            reset();
            return false;
        }
        if (targetFps != configuredFps || capFps != fpsCap) {
            reset();
            configuredFps = targetFps;
            fpsCap = capFps;
        }
        long interval = now - previous;
        if (!hasPrevious || interval <= 0 || interval >= DISCONTINUITY_NANOS) {
            clearHistory();
            previous = now;
            hasPrevious = true;
            return false;
        }
        previous = now;
        frames++;
        windowNanos += interval;
        if (windowNanos < WINDOW_NANOS) return slow;

        double fps = frames * 1_000_000_000.0 / windowNanos;
        double enter = capFps > 0 ? Math.min(targetFps, capFps * .90) : targetFps;
        double exit = capFps > 0 ? Math.min(enter * 1.15, capFps * .96) : enter * 1.15;
        if (slow ? fps >= exit : fps < enter) {
            if (++consecutive == (slow ? EXIT_WINDOWS : ENTER_WINDOWS)) {
                slow = !slow;
                consecutive = 0;
            }
        } else {
            consecutive = 0;
        }
        windowNanos = 0;
        frames = 0;
        return slow;
    }

    void reset() {
        configuredFps = 0;
        fpsCap = 0;
        hasPrevious = false;
        clearHistory();
    }

    private void clearHistory() {
        windowNanos = 0;
        frames = 0;
        consecutive = 0;
        slow = false;
    }
}
