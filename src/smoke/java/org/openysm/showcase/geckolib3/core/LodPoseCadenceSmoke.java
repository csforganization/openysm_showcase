package org.openysm.showcase.geckolib3.core;

import org.openysm.showcase.geckolib3.core.util.RateLimiter;

/** Pose scheduling is independent of the rate at which gameplay advances the animation clock. */
public final class LodPoseCadenceSmoke {
    public static void main(String[] args) {
        var limiter = new RateLimiter();
        for (int unavailable : new int[]{0, -1}) {
            limiter.setRefreshRate(unavailable);
            limiter.reset();
            check(limiter.getInterval() == 1.0f / 60 && limiter.request(0) && limiter.request(0.05f),
                    "unknown display refresh cannot freeze tick-gated poses");
        }
        limiter.setRefreshRate(144);
        check(limiter.getInterval() == 1.0f / 144, "valid display refresh is preserved");
        var cadence = new LodPoseCadence();
        int full = 0, reduced = 0;
        for (int frame = 0; frame < 600; frame++) {
            if (cadence.sample(false, frame / 3f, 3)) full++;
        }
        for (int frame = 0; frame < 600; frame++) {
            if (cadence.sample(true, frame / 3f, 3)) reduced++;
        }
        check(full == 600 && reduced == 50, "ten seconds at 60 FPS should schedule 600 vs 50 poses");
        check(!cadence.sample(true, 199.75f, 3), "intermediate frame reuses the pose");
        cadence.invalidate();
        check(cadence.sample(true, 199.75f, 3), "changed action, values or expression request a fresh pose");
        check(!cadence.sample(true, 199.75f, 3), "change is consumed exactly once");
        check(cadence.needsSampleOnChange(false) && cadence.sample(false, 199.75f, 3)
                && !cadence.needsSampleOnChange(false), "returning to full immediately samples at the current time");
        check(cadence.sample(true, 199.75f, 3), "reentry starts with a current pose");
        cadence.reset();
        check(cadence.sample(true, 0, 3), "model reset never reuses the previous model's pose");

        for (int id = 0; id < 4; id++) {
            var phase = new LodPoseCadence();
            check(phase.sample(true, 0, id), "first frame is available for every entity");
            check(!phase.sample(true, id + .9f, id) && phase.sample(true, id + 1, id), "crowd resumes on staggered ticks");
        }
        System.out.printf("LOD pose cadence passed: %d -> %d scheduled samples; action refresh, restore and staggering.%n", full, reduced);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
