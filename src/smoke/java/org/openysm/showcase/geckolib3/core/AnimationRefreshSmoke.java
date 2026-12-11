package org.openysm.showcase.geckolib3.core;

import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.keyframe.BoneAnimationQueue;
import org.openysm.showcase.geckolib3.core.keyframe.ConstantPoint;
import org.openysm.showcase.geckolib3.core.snapshot.BoneTopLevelSnapshot;
import org.openysm.showcase.geckolib3.core.util.RateLimiter;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;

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
        checkExitBlend();
    }

    private static void checkExitBlend() {
        var bone = new GeoBone("test_blend", false, false, false, 0, 0, 0, 0, 0, 0);
        var animated = new AnimatedGeoBone(bone, new float[12], 0, new float[3], 0);
        var queue = new BoneAnimationQueue(new BoneTopLevelSnapshot(animated));
        var provider = queue.transformProviderRecord;
        for (int tick = 0; tick <= 3; tick++) {
            // Interleave the channels: the provider reuses its output within a bone and across frames.
            queue.rotationQueue = new ConstantPoint(0, 3, new Vector3f(15, 0, 0), null);
            check(provider.getRotation(null).percentCompleted == 0, "running rotation input");
            queue.positionQueue = new ConstantPoint(tick, 3, new Vector3f(12, 0, 0), null);
            var position = new Vector3f();
            provider.getPosition(null).applyLinearBlendTo(position);
            check(Math.abs(position.x - (12 - 4 * tick)) < 0.0001f, "position fades toward rest at tick " + tick);
            queue.scaleQueue = new ConstantPoint(0, 3, new Vector3f(2, 2, 2), null);
            check(provider.getScale(null).percentCompleted == 0, "continuing scale unaffected by position fade");
        }
        System.out.println("Predicate transform samples fade independently across channels and frames.");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
