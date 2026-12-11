package org.openysm.showcase.geckolib3.core.keyframe.bone;

import org.openysm.showcase.geckolib3.core.util.MathUtil;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.joml.Vector3f;

public class LinearKeyFrame extends BoneKeyFrame {

    private final Vector3v endPoint;

    private final Vector3v postPoint;

    public LinearKeyFrame(float startTick, float totalTick, Vector3v beginPoint, Vector3v endPoint, Vector3v postPoint) {
        super(startTick, totalTick, beginPoint);
        this.endPoint = endPoint;
        this.postPoint = postPoint;
    }

    @Override
    protected boolean hasConstantPoint() {
        return beginPoint.sameConstant(endPoint) && beginPoint.sameConstant(postPoint);
    }

    @Override
    public boolean canSkipEvaluation() {
        return beginPoint.canSkipEvaluation() && endPoint.canSkipEvaluation() && postPoint.canSkipEvaluation();
    }

    @Override
    public int zeroAxes() {
        return beginPoint.zeroAxes() & endPoint.zeroAxes() & postPoint.zeroAxes();
    }

    @Override
    public Vector3f evaluate(ExpressionEvaluator<?> evaluator, float percentCompleted, Vector3f target) {
        if (isBegin(percentCompleted)) {
            return this.beginPoint.eval(evaluator, target);
        }
        if (isEnd(percentCompleted)) {
            return this.postPoint.eval(evaluator, target);
        }
        Vector3f end = this.endPoint.eval(evaluator, EvaluationScratch.SECOND.get());
        this.beginPoint.eval(evaluator, target);
        MathUtil.lerpValues(percentCompleted, target, end, target);
        return target;
    }
}
