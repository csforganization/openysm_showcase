package org.openysm.showcase.geckolib3.core.molang.value;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.molang.parser.ast.Expression;
import org.openysm.showcase.molang.parser.ast.FloatExpression;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.molang.runtime.ExpressionEvaluatorImpl;
import org.openysm.showcase.molang.runtime.binding.ValueConversions;

import java.util.List;

public class MolangValue implements IValue {

    private final List<Expression> expressions;

    private final boolean isScript;
    private final boolean published;

    private final boolean constant;
    private final float constFloat;
    private final Float constBoxed;

    // 非 script 且只有一条表达式时走 primitive 路径，省掉中间装箱
    private final Expression single;
    private volatile Boolean poseEvaluationSkippable;
    private volatile Boolean renderedPoseRead;

    public MolangValue(List<Expression> list, boolean isScript) {
        this(list, isScript, false);
    }

    public MolangValue(List<Expression> list, boolean isScript, boolean published) {
        this.expressions = list;
        this.published = published;
        this.isScript = isScript;

        Expression onlyOne = (!isScript && list != null && list.size() == 1) ? list.get(0) : null;
        this.single = onlyOne;

        if (onlyOne instanceof FloatExpression fe) {
            this.constant = true;
            this.constFloat = fe.value();
            this.constBoxed = fe.boxed();
        } else {
            this.constant = false;
            this.constFloat = 0.0f;
            this.constBoxed = null;
        }
    }

    @Override
    public boolean canSkipPoseEvaluation() {
        if (getClass() != MolangValue.class || this.single == null) {
            return false;
        }
        if (this.constant) {
            return true;
        }
        Boolean skippable = this.poseEvaluationSkippable;
        if (skippable == null) {
            skippable = PoseExpressionSafety.canSkip(this.single);
            this.poseEvaluationSkippable = skippable;
        }
        return skippable;
    }

    @Override
    public boolean readsRenderedPose() {
        if (getClass() != MolangValue.class) {
            return true;
        }
        Boolean reads = this.renderedPoseRead;
        if (reads == null) {
            reads = RenderedPoseReads.containsRead(this.expressions);
            this.renderedPoseRead = reads;
        }
        return reads;
    }

    @Override
    public float evalAsFloat(ExpressionEvaluator<?> evaluator) {
        if (this.constant) {
            return this.constFloat;
        }
        if (this.single != null) {
            if (this.published) {
                return evaluator instanceof ExpressionEvaluatorImpl<?> impl
                        ? impl.evaluatePublished(() -> evaluator.evalAsFloat(this.single), 0.0f) : 0.0f;
            }
            try {
                return evaluator.evalAsFloat(this.single);
            } catch (Throwable th) {
                OpenYsmShowcase.LOGGER.debug("Failed to evaluate molang expression.", th);
                return 0.0f;
            }
        }
        return ValueConversions.asFloat(evalSafe(evaluator));
    }

    @Override
    public boolean evalAsBoolean(ExpressionEvaluator<?> evaluator) {
        if (this.constant) {
            return this.constFloat != 0.0f;
        }
        if (this.single != null) {
            if (this.published) {
                return evaluator instanceof ExpressionEvaluatorImpl<?> impl
                        ? impl.evaluatePublished(() -> evaluator.evalAsBoolean(this.single), false) : false;
            }
            try {
                return evaluator.evalAsBoolean(this.single);
            } catch (Throwable th) {
                OpenYsmShowcase.LOGGER.debug("Failed to evaluate molang expression.", th);
                return false;
            }
        }
        return ValueConversions.asBoolean(evalSafe(evaluator));
    }

    @Override
    public Object evalUnsafe(ExpressionEvaluator<?> evaluator) {
        if (this.constant) {
            return this.constBoxed;
        }
        if (this.published) {
            return evaluator instanceof ExpressionEvaluatorImpl<?> impl
                    ? impl.evaluatePublished(() -> evaluator.evalAll(this.expressions, this.isScript), null) : null;
        }
        return evaluator.evalAll(this.expressions, this.isScript);
    }
}
