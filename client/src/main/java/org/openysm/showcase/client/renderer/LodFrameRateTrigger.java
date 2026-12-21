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
    private int level;
    private int lastRequest;

    int sample(long now, int targetFps, int capFps, int ceiling) {
        if (targetFps <= 0) {
            reset();
            return 0;
        }
        if (targetFps != configuredFps || capFps != fpsCap) {
            reset();
            configuredFps = targetFps;
            fpsCap = capFps;
        }
        level = Math.min(ceiling, level);
        long interval = now - previous;
        if (!hasPrevious || interval <= 0 || interval >= DISCONTINUITY_NANOS) {
            clearHistory();
            previous = now;
            hasPrevious = true;
            return 0;
        }
        previous = now;
        frames++;
        windowNanos += interval;
        if (windowNanos < WINDOW_NANOS) return level;

        double fps = frames * 1_000_000_000.0 / windowNanos;
        double enter = capFps > 0 ? Math.min(targetFps, capFps * .90) : targetFps;
        double exit = capFps > 0 ? Math.min(enter * 1.15, capFps * .96) : enter * 1.15;
        double ratio = fps / enter;
        int requested = ratio >= 1 ? 0 : ratio >= .85 ? 1 : ratio >= .7 ? 2 : ratio >= .55 ? 3 : ratio >= .4 ? 4 : 5;
        if (level > 0 && requested == 0 && fps < exit) requested = 1;
        requested = Math.min(ceiling, requested);
        if (requested > level) {
            // A sustained severe drop should not build four intermediate meshes on a slow device.
            consecutive = lastRequest > level ? consecutive + 1 : 1;
            if (consecutive >= ENTER_WINDOWS) {
                level = Math.min(lastRequest, requested);
                consecutive = 0;
            }
        } else if (requested < level) {
            consecutive = lastRequest < level ? consecutive + 1 : 1;
            if (consecutive >= EXIT_WINDOWS) {
                level--;
                consecutive = EXIT_WINDOWS - 1;
            }
        } else consecutive = 0;
        lastRequest = requested;
        windowNanos = 0;
        frames = 0;
        return level;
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
        lastRequest = level = 0;
    }
}
