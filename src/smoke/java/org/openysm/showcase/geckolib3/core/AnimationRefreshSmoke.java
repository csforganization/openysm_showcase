package org.openysm.showcase.geckolib3.core;

import org.openysm.showcase.geckolib3.core.util.RateLimiter;

/** The ordinary animation clock must still work when the display refresh rate is unavailable. */
public final class AnimationRefreshSmoke {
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
        System.out.println("Ordinary animation refresh passed, including unavailable display refresh.");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
