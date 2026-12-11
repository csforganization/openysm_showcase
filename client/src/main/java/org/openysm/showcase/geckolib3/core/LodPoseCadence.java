package org.openysm.showcase.geckolib3.core;

/** Schedules pose samples on the existing animation clock, not a slower animation timeline. */
final class LodPoseCadence {
    private static final float INTERVAL_TICKS = 4f;
    private boolean reduced;
    private boolean dirty;
    private float next;

    boolean needsSampleOnChange(boolean useLod) {
        return useLod != reduced || (useLod && dirty);
    }

    boolean sample(boolean useLod, float seekTime, int entityId) {
        if (!useLod) {
            if (reduced || dirty) reset();
            return true;
        }
        if (!reduced || dirty || seekTime >= next) {
            // Every entity samples its first frame. Stagger subsequent samples for crowds entering together.
            next = seekTime + (reduced ? INTERVAL_TICKS : 1 + (entityId & 3));
            reduced = true;
            dirty = false;
            return true;
        }
        return false;
    }

    void invalidate() {
        dirty = true;
    }

    void reset() {
        reduced = false;
        dirty = false;
        next = 0;
    }
}
