package org.openysm.showcase.client.renderer;

import static org.openysm.showcase.client.renderer.CrowdRenderDetail.ANIMATION;
import static org.openysm.showcase.client.renderer.CrowdRenderDetail.GEOMETRY;

/** Deterministic world-view boundaries and independent LOD triggers without a game window. */
public final class CrowdRenderDetailSmoke {
    private static final double OUTSIDE_NEAR = 8 * 8;

    public static void main(String[] args) {
        distance();
        crowd();
        frameRate();
        System.out.println("LOD triggers passed: independent crowd/distance/FPS, effect bits, near protection, hysteresis, cap, pause, and reset.");
    }

    private static void distance() {
        var gate = new CrowdRenderDetail.Frame();
        var world = new Object();
        gate.begin(world, GEOMETRY, 0, 32, 0, 0, 0);
        check(gate.detail(false, Math.nextDown(1024d)) == 0, "custom distance stays full below threshold");
        check(gate.detail(false, 1024) == GEOMETRY, "distance alone activates the chosen effect");
        check(gate.detail(true, 2048) == 0, "local and camera bodies stay full");
        check(gate.detail(false, Double.NaN) == 0 && gate.detail(false, Double.POSITIVE_INFINITY) == 0,
                "invalid distances stay full");
        gate.end();
        check(gate.detail(false, 2048) == 0, "outside the world pass stays full");
        gate.begin(world, ANIMATION, 0, 12, 0, 0, 0);
        check(gate.detail(false, 144) == ANIMATION, "threshold change is immediate and can choose just animation");
        gate.end();
        gate.begin(world, ANIMATION | GEOMETRY, 0, 0, 0, 0, 0);
        check(gate.detail(false, 2048) == 0, "all triggers disabled");
        gate.end();
        gate.begin(world, ANIMATION | GEOMETRY, 12, 12, 30, 60, 0);
        check(gate.detail(false, 144) == (ANIMATION | GEOMETRY), "a distance match does not require the other enabled triggers");
        gate.end();
        gate.begin(world, 0, 12, 12, 30, 60, 17_000_000L);
        check(gate.detail(false, 2048) == 0, "a master disable masks all effects immediately");
        gate.end();
    }

    private static void crowd() {
        var gate = new CrowdRenderDetail.Frame();
        var world = new Object();
        int both = ANIMATION | GEOMETRY;
        gate.begin(world, both, 12, 0, 0, 0, 0);
        for (int i = 0; i < 24; i++) check(gate.detail(false, OUTSIDE_NEAR) == 0, "looking up effects must not count bodies");
        gate.end();
        gate.begin(world, both, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "a prepass cannot create a false crowd");
        for (int i = 0; i < 12; i++) gate.countBody();
        gate.end();
        gate.begin(world, both, 12, 0, 0, 0, 0);
        check(gate.detail(false, Math.nextDown(OUTSIDE_NEAR)) == 0, "crowd cannot reduce near bodies");
        check(gate.detail(false, OUTSIDE_NEAR) == both, "crowd alone applies both effects");
        for (int i = 0; i < 9; i++) gate.countBody();
        gate.end();
        gate.begin(world, both, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == both, "crowd is retained at 75% of the configured threshold");
        gate.end();
        gate.begin(world, both, 12, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "crowd stops below the lower threshold");
        for (int i = 0; i < 12; i++) gate.countBody();
        gate.end();
        gate.begin(world, both, 13, 0, 0, 0, 0);
        check(gate.detail(false, OUTSIDE_NEAR) == 0, "changing the crowd threshold resets the previous decision");
        for (int i = 0; i < 13; i++) gate.countBody();
        gate.end();
        gate.begin(new Object(), both, 13, 0, 0, 0, 0);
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
        check(scene.frame(50, 40, 60) == GEOMETRY, "sustained low FPS alone triggers geometry for one far entity");
        check(scene.protectedDetail == 0 && scene.nearDetail == 0, "low FPS cannot reduce protected or nearby bodies");
        for (int i = 0; i < 28; i++) check(scene.frame(17, 40, 60) == GEOMETRY, "brief recovery must not pop LOD off");
        for (int i = 0; i < 80; i++) scene.frame(17, 40, 60);
        check(scene.frame(17, 40, 60) == 0, "sustained recovery restores full detail");
        for (int i = 0; i < 100; i++) check(scene.frame(34, 90, 30) == 0, "intentional 30 FPS cap is not GPU pressure");
        for (int i = 0; i < 30; i++) scene.frame(50, 90, 30);
        check(scene.frame(50, 90, 30) == GEOMETRY, "falling well below the FPS cap still triggers");
        check(scene.frame(10, 0, 0) == 0, "pause, disable or foreground loss invalidates the FPS signal");
        check(scene.frame(100, 90, 30) == 0, "no inherited FPS signal on resume");
        for (int i = 0; i < 30; i++) scene.frame(50, 90, 30);
        check(scene.frame(50, 90, 30) == GEOMETRY, "FPS trigger can re-arm after resume");
        check(scene.frame(1500, 90, 30) == 0, "a discontinuity clears the old sample window");
    }

    private static final class FpsScene {
        final CrowdRenderDetail.Frame gate = new CrowdRenderDetail.Frame();
        final Object world = new Object();
        long now = -2_500_000_000L;
        int protectedDetail, nearDetail;

        int frame(int advanceMs, int threshold, int limit) {
            now += advanceMs * 1_000_000L;
            gate.begin(world, GEOMETRY, 0, 0, threshold, limit, now);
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
