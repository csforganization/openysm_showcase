package org.openysm.showcase.geckolib3.core.keyframe.bone;

import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.joml.Vector3f;

public class TransitionKeyFrame extends BoneKeyFrame {

    private final Vector3v postPoint;

    public TransitionKeyFrame(float firstStartTick, Vector3v firstPoint, Vector3v postPoint) {
        super(0.0f, firstStartTick, firstPoint);
        this.postPoint = postPoint;
    }

    @Override
    protected boolean hasConstantPoint() {
        return beginPoint.sameConstant(postPoint);
    }

    @Override
    public boolean canSkipEvaluation() {
        return beginPoint.canSkipEvaluation() && postPoint.canSkipEvaluation();
    }

    @Override
    public int zeroAxes() {
        return beginPoint.zeroAxes() & postPoint.zeroAxes();
    }

    @Override
    public Vector3f evaluate(ExpressionEvaluator<?> evaluator, float percentCompleted, Vector3f target) {
        if (!isEnd(percentCompleted)) {
            return this.beginPoint.eval(evaluator, target);
        }
        return this.postPoint.eval(evaluator, target);
    }

    public Vector3f evaluate(ExpressionEvaluator<?> evaluator) {
        return this.beginPoint.eval(evaluator);
    }

    public Vector3f evaluate(ExpressionEvaluator<?> evaluator, Vector3f target) {
        return this.beginPoint.eval(evaluator, target);
    }
}
