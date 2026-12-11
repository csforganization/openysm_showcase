package org.openysm.showcase.geckolib3.core.keyframe.bone;

import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.joml.Vector3f;

public abstract class BoneKeyFrame {

    public final float startTick;
    public final float totalTick;
    public final float endTick;
    public final Vector3v beginPoint;

    public BoneKeyFrame(float startTick, float totalTick, Vector3v beginPoint) {
        this.startTick = startTick;
        this.totalTick = totalTick;
        this.endTick = startTick + totalTick;
        this.beginPoint = beginPoint;
    }

    public Vector3f evaluate(ExpressionEvaluator<?> evaluator, float percentCompleted) {
        return evaluate(evaluator, percentCompleted, new Vector3f());
    }

    public abstract Vector3f evaluate(ExpressionEvaluator<?> evaluator, float percentCompleted, Vector3f target);

    /** Axes that stay zero for the entire authored segment. */
    public abstract int zeroAxes();

    protected abstract boolean hasConstantPoint();

    /** Whether omitting this segment preserves externally observable expression effects. */
    public abstract boolean canSkipEvaluation();

    /** Returns a fixed segment value without running any MoLang. */
    public final @org.jetbrains.annotations.Nullable Vector3f constantPoint() {
        return hasConstantPoint() ? beginPoint.eval(null) : null;
    }

    public float getStartTick() {
        return this.startTick;
    }

    public float getTotalTick() {
        return this.totalTick;
    }

    public float getEndTick() {
        return this.endTick;
    }

    // TODO 可能存在精度问题
    // https://github.com/TartaricAcid/TouhouLittleMaid/blob/1.20/src/main/java/com/github/tartaricacid/touhoulittlemaid/geckolib3/core/keyframe/bone/BoneKeyFrame.java#L38
    public static boolean isBegin(float percentCompleted) {
        return percentCompleted < 0.00001f;
    }

    public static boolean isEnd(float percentCompleted) {
        return percentCompleted > 0.99999f;
    }
}
