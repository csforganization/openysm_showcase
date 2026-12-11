package org.openysm.showcase.geckolib3.core.molang.value;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.molang.runtime.binding.ValueConversions;

public interface IValue {
    Object evalUnsafe(ExpressionEvaluator<?> evaluator);

    /** Whether a pose sample may omit this evaluation without dropping effects. Its result need not be constant. */
    default boolean canSkipPoseEvaluation() {
        return false;
    }

    /** Whether this value may read the rendered bone pose, independently of any other effects. */
    default boolean readsRenderedPose() {
        return true;
    }

    default float evalAsFloat(ExpressionEvaluator<?> evaluator) {
        return ValueConversions.asFloat(evalSafe(evaluator));
    }

    default int evalAsInt(ExpressionEvaluator<?> evaluator) {
        return ValueConversions.asInt(evalSafe(evaluator));
    }

    default boolean evalAsBoolean(ExpressionEvaluator<?> evaluator) {
        return ValueConversions.asBoolean(evalSafe(evaluator));
    }

    default Object evalSafe(ExpressionEvaluator<?> evaluator) {
        try {
            return evalUnsafe(evaluator);
        } catch (Throwable th) {
            OpenYsmShowcase.LOGGER.debug("Failed to evaluate molang expression.", th);
            return null;
        }
    }
}