package org.openysm.showcase.geckolib3.core.molang.value;

import org.openysm.showcase.geckolib3.core.molang.builtin.QueryBinding;
import org.openysm.showcase.geckolib3.core.molang.builtin.math.*;
import org.openysm.showcase.molang.parser.ast.BinaryExpression;
import org.openysm.showcase.molang.parser.ast.CallExpression;
import org.openysm.showcase.molang.parser.ast.Expression;
import org.openysm.showcase.molang.parser.ast.FloatExpression;
import org.openysm.showcase.molang.parser.ast.TernaryConditionalExpression;
import org.openysm.showcase.molang.parser.ast.UnaryExpression;
import org.openysm.showcase.molang.parser.ast.VariableExpression;
import org.openysm.showcase.molang.runtime.Function;

import java.util.Set;

/** Proves only a bounded subset of parsed pose expressions skippable; never evaluates them. */
final class PoseExpressionSafety {
    private static final int MAX_DEPTH = 64;
    private static final int MAX_NODES = 1024;

    // Exact built-in implementations only: a custom function or subclass can have effects.
    private static final Set<Class<? extends Function>> PURE_MATH = Set.of(
            Floor.class, Round.class, Ceil.class, Trunc.class,
            Clamp.class, Max.class, Min.class, Abs.class, Exp.class, Ln.class, Sqrt.class, Mod.class, Pow.class,
            Sin.class, Cos.class, ACos.class, ASin.class, Atan.class, ATan2.class,
            Lerp.class, LerpRotate.class, HermitBlend.class, MinAngle.class);

    private int remainingNodes = MAX_NODES;

    private PoseExpressionSafety() {}

    static boolean canSkip(Expression expression) {
        return new PoseExpressionSafety().isSafe(expression, 1);
    }

    private boolean isSafe(Expression expression, int depth) {
        if (depth > MAX_DEPTH || --this.remainingNodes < 0) {
            return false;
        }
        int childDepth = depth + 1;
        return switch (expression) {
            case FloatExpression ignored -> true;
            case VariableExpression variable -> variable.getClass() == VariableExpression.class
                    && variable.target() == SafeQuery.ANIM_TIME;
            case UnaryExpression unary -> switch (unary.op()) {
                case LOGICAL_NEGATION, ARITHMETICAL_NEGATION -> isSafe(unary.expression(), childDepth);
                default -> false;
            };
            case BinaryExpression binary -> switch (binary.op()) {
                case ADD, SUB, MUL, DIV, AND, OR, LT, LTE, GT, GTE, EQ, NEQ, CONDITIONAL, NULL_COALESCE ->
                        isSafe(binary.left(), childDepth) && isSafe(binary.right(), childDepth);
                default -> false;
            };
            case TernaryConditionalExpression ternary -> isSafe(ternary.condition(), childDepth)
                    && isSafe(ternary.trueExpression(), childDepth) && isSafe(ternary.falseExpression(), childDepth);
            case CallExpression call -> isSafeCall(call, childDepth);
            case null, default -> false;
        };
    }

    private boolean isSafeCall(CallExpression call, int childDepth) {
        Function function = call.function();
        Function.ArgumentCollection arguments = call.arguments();
        if (!PURE_MATH.contains(function.getClass()) || arguments.getClass() != Function.ArgumentCollection.class) {
            return false;
        }
        int size = arguments.size();
        // Only call the arity check after proving this is a known implementation.
        if (!function.validateArgumentSize(size)) {
            return false;
        }
        for (int i = 0; i < size; i++) {
            if (!isSafe(arguments.getExpression(i), childDepth)) {
                return false;
            }
        }
        return true;
    }

    private static final class SafeQuery {
        private static final Object ANIM_TIME = QueryBinding.INSTANCE.getProperty("anim_time");
    }
}
