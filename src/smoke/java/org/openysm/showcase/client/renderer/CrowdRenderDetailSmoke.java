package org.openysm.showcase.client.renderer;

/** One-frame crowd detection, hysteresis, and full-detail boundaries independent of a game window. */
public final class CrowdRenderDetailSmoke {
    public static void main(String[] args) {
        var gate = new CrowdRenderDetail.Frame();
        Object world = new Object();
        double far = 400;
        gate.begin(world, true);
        for (int i = 0; i < CrowdRenderDetail.START_COUNT; i++) check(!gate.body(false, far), "first frame stays full");
        gate.end();
        check(!gate.body(false, far), "submissions outside a world pass stay full");
        gate.begin(world, true);
        check(!gate.body(true, far), "local and camera bodies stay full");
        check(!gate.body(false, Math.nextDown(far)), "near stays full");
        check(!gate.body(false, Double.NaN) && !gate.body(false, Double.POSITIVE_INFINITY), "invalid distances stay full");
        check(gate.body(false, far), "threshold uses real squared distance");
        check(gate.body(false, far), "enter retention count");
        gate.end();
        gate.begin(world, true);
        check(gate.body(false, far), "counts above the lower threshold keep LOD active");
        gate.end();
        gate.begin(world, true);
        check(!gate.body(false, far), "a sparse scene exits LOD");
        for (int i = 1; i < CrowdRenderDetail.START_COUNT; i++) gate.body(false, far);
        gate.end();
        gate.begin(world, false);
        check(!gate.body(false, far), "disabling immediately restores full detail");
        gate.end();
        gate.begin(world, true);
        check(!gate.body(false, far), "reenabling starts with fresh crowd data");
        for (int i = 1; i < CrowdRenderDetail.START_COUNT; i++) gate.body(false, far);
        gate.end();
        gate.begin(new Object(), true);
        check(!gate.body(false, far), "a new world cannot inherit the prior world's crowd");
        gate.end();
        System.out.println("Crowd world render policy passed: crowd hysteresis, squared distance, protected bodies and immediate disable.");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
