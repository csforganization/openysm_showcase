package org.openysm.showcase.client.renderer;

import org.openysm.showcase.config.LodStrength;

/** Deterministic world-view boundaries and independent LOD triggers without a game window. */
public final class CrowdRenderDetailSmoke {
    private static final int QUALITY_LEVEL = LodStrength.QUALITY.level();
    private static final double OUTSIDE_NEAR = 8 * 8;

    public static void main(String[] args) {
        distance();
        crowd();
        crowdSteps();
        frameRate();
        levels();
        System.out.println("Adaptive LOD passed: independent max, all five ceilings, 2-block range, hysteresis, cap, pause and reset.");
    }

    private static void levels() {
        var gate = new CrowdRenderDetail.Frame();
        var world = new Object();
        int[] distances = {7, 8, 16, 24, 40, 56};
        for (var strength : LodStrength.values()) {
            gate.begin(world, strength.level(), 0, 8, 0, 0, 0);
            for (int i = 0; i < distances.length; i++) {
                check(gate.detail(false, distances[i] * distances[i]) == Math.min(strength.level(), i), "distance band " + i);
            }
            gate.end();
        }
        gate.begin(world, 5, 0, 2, 0, 0, 0);
        check(gate.detail(false, 3.99) == 0 && gate.detail(false, 4) == 1, "two-block distance-only boundary");
        gate.end();
        int[] bodies = {8, 11, 14, 17, 20};
        for (int i = 0; i < bodies.length; i++) {
            gate.begin(world, 5, 8, 8, 0, 0, 0);
            for (int j = 0; j < bodies[i]; j++) gate.countBody();
            gate.end();
            gate.begin(world, 5, 8, 8, 0, 0, 0);
            check(gate.detail(false, 1) == i + 1 && gate.detail(false, 24 * 24) == Math.max(3, i + 1), "crowd versus distance");
            gate.end();
        }
        long now = 0;
        for (int i = 0; i < 36; i++) {
            gate.begin(world, 5, 8, 8, 60, 0, now += 100_000_000L);
            for (int j = 0; j < 11; j++) gate.countBody();
            check(gate.detail(true, 1) == 0, "protected camera");
            if (i == 5) check(gate.detail(false, 25) == 2 && gate.detail(false, 24 * 24) == 3, "maximum, not sum");
            if (i >= 10) check(gate.detail(false, 25) == 5, "sustained low FPS overrides nearby distance and crowd");
            gate.end();
        }
        int previous = 5;
        for (int i = 0; i < 360; i++) {
            gate.begin(world, 5, 0, 8, 60, 0, now += 12_000_000L);
            int current = gate.detail(false, 25);
            check(current <= previous && current >= previous - 1, "gradual recovery");
            previous = current;
            gate.end();
        }
        check(previous == 0, "healthy near model returns to full detail");
        int[] millis = {18, 21, 27, 35, 50};
        for (int i = 0; i < millis.length; i++) {
            var sensor = new LodFrameRateTrigger();
            int level = 0;
            for (int j = 0; j < 100; j++) level = sensor.sample(now += millis[i] * 1_000_000L, 60, 0, 5);
            check(level == i + 1, "FPS severity " + millis[i] + "ms");
        }
    }

    private static void crowdSteps() {
        for (int threshold : new int[]{2, 3, 8, 13, 128}) {
            var world = new Object();
            for (var ceiling : LodStrength.values()) {
                var gate = new CrowdRenderDetail.Frame();
                int[] expected = {0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 5, 5, 5};
                for (int i = 0; i < expected.length; i++) {
                    int bodies = threshold - 1 + i;
                    gate.begin(world, ceiling.level(), threshold, 0, 0, 0, 0);
                    for (int j = 0; j < bodies; j++) gate.countBody();
                    gate.end();
                    gate.begin(world, ceiling.level(), threshold, 0, 0, 0, 0);
                    check(gate.detail(false, 1) == Math.min(expected[i], ceiling.level()),
                            "crowd threshold=" + threshold + " bodies=" + bodies + " ceiling=" + ceiling);
                    gate.end();
                }
            }
        }
        System.out.println("Crowd levels passed: +3 per tier at thresholds 2/3/8/13/128, all ceilings.");
    }

    private static void distance() {
        var gate = new CrowdRenderDetail.Frame();
        var world = new Object();
        gate.begin(world, QUALITY_LEVEL, 0, 32, 0, 0, 0);
        check(gate.detail(false, Math.nextDown(1024d)) == 0, "custom distance stays full below threshold");
        check(gate.detail(false, 1024) == QUALITY_LEVEL, "distance alone activates the chosen effect");
        check(gate.detail(true, 2048) == 0, "local and camera bodies stay full");
        check(gate.detail(false, Double.NaN) == 0 && gate.detail(false, Double.POSITIVE_INFINITY) == 0,
                "invalid distances stay full");
        gate.end();
        check(gate.detail(false, 2048) == 0, "outside the world pass stays full");
        gate.begin(world, QUALITY_LEVEL, 0, 12, 0, 0, 0);
        check(gate.detail(false, 144) == QUALITY_LEVEL, "threshold change is immediate");
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 0, 0, 0, 0, 0);
        check(gate.detail(false, 2048) == 0, "all triggers disabled");
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 12, 12, 30, 60, 0);
        check(gate.detail(false, 144) == QUALITY_LEVEL, "a distance match does not require the other enabled triggers");
        gate.end();
        gate.begin(world, 0, 12, 12, 30, 60, 17_000_000L);
        check(gate.detail(false, 2048) == 0, "a master disable masks all effects immediately");
        gate.end();
    }

    private static void crowd() {
        var gate = new CrowdRenderDetail.Frame();
        var world = new Object();
        gate.begin(world, QUALITY_LEVEL, 12, 0, 0, 0, 0);
        for (int i = 0; i < 24; i++) check(gate.detail(false, OUTSIDE_NEAR) == 0, "looking up effects must not count bodies");
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "a prepass cannot create a false crowd");
        for (int i = 0; i < 12; i++) gate.countBody();
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 12, 0, 0, 0, 0);
        check(gate.detail(false, Math.nextDown(OUTSIDE_NEAR)) == QUALITY_LEVEL, "crowd applies independently of distance");
        check(gate.detail(false, OUTSIDE_NEAR) == QUALITY_LEVEL, "crowd alone reduces geometry");
        for (int i = 0; i < 9; i++) gate.countBody();
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == QUALITY_LEVEL, "crowd is retained at 75% of the configured threshold");
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "crowd stops below the lower threshold");
        for (int i = 0; i < 12; i++) gate.countBody();
        gate.end();
        gate.begin(world, QUALITY_LEVEL, 13, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "changing the crowd threshold resets the previous decision");
        for (int i = 0; i < 13; i++) gate.countBody();
        gate.end();
        gate.begin(new Object(), QUALITY_LEVEL, 13, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "a new world cannot inherit a crowd");
        gate.end();
    }

    private static void frameRate() {
        var scene = new FpsScene();
        check(scene.frame(0, 40, 60) == 0, "first FPS frame has no elapsed sample");
        check(scene.frame(700, 40, 60) == 0, "one long frame cannot enter LOD");
        for (int i = 0; i < 75; i++) check(scene.frame(17, 40, 60) == 0, "healthy frames discard the one-off spike");
        for (int i = 0; i < 10; i++) check(scene.frame(50, 40, 60) == 0, "one slow window is insufficient");
        for (int i = 0; i < 19; i++) scene.frame(50, 40, 60);
        check(scene.frame(50, 40, 60) == QUALITY_LEVEL, "sustained low FPS alone triggers geometry for one far entity");
        check(scene.protectedDetail == 0 && scene.nearDetail == QUALITY_LEVEL, "FPS applies nearby but not to self");
        for (int i = 0; i < 28; i++) check(scene.frame(17, 40, 60) == QUALITY_LEVEL, "brief recovery must not pop LOD off");
        for (int i = 0; i < 80; i++) scene.frame(17, 40, 60);
        check(scene.frame(17, 40, 60) == 0, "sustained recovery restores full detail");
        for (int i = 0; i < 100; i++) check(scene.frame(34, 90, 30) == 0, "intentional 30 FPS cap is not GPU pressure");
        for (int i = 0; i < 30; i++) scene.frame(50, 90, 30);
        check(scene.frame(50, 90, 30) == QUALITY_LEVEL, "falling well below the FPS cap still triggers");
        check(scene.frame(10, 0, 0) == 0, "pause, disable or foreground loss invalidates the FPS signal");
        check(scene.frame(100, 90, 30) == 0, "no inherited FPS signal on resume");
        for (int i = 0; i < 30; i++) scene.frame(50, 90, 30);
        check(scene.frame(50, 90, 30) == QUALITY_LEVEL, "FPS trigger can re-arm after resume");
        check(scene.frame(1500, 90, 30) == 0, "a discontinuity clears the old sample window");
    }

    private static final class FpsScene {
        final CrowdRenderDetail.Frame gate = new CrowdRenderDetail.Frame();
        final Object world = new Object();
        long now = -2_500_000_000L;
        int protectedDetail, nearDetail;

        int frame(int advanceMs, int threshold, int limit) {
            now += advanceMs * 1_000_000L;
            gate.begin(world, QUALITY_LEVEL, 0, 0, threshold, limit, now);
            int result = gate.detail(false, OUTSIDE_NEAR);
            protectedDetail = gate.detail(true, OUTSIDE_NEAR);
            nearDetail = gate.detail(false, OUTSIDE_NEAR - 1);
            gate.end();
            return result;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
