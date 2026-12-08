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
    public Vector3v declaredPrePoint() {
        return this.endPoint;
    }

    @Override
    public Vector3v declaredPostPoint() {
        return this.postPoint;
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
