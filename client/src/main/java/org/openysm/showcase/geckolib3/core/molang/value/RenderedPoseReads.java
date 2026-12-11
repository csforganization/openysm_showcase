package org.openysm.showcase.geckolib3.core.molang.value;

import org.openysm.showcase.client.animation.molang.functions.ysm.BoneParamFunction;
import org.openysm.showcase.molang.parser.ast.AssignableVariableExpression;
import org.openysm.showcase.molang.parser.ast.BinaryExpression;
import org.openysm.showcase.molang.parser.ast.BinaryOperationExpression;
import org.openysm.showcase.molang.parser.ast.CallExpression;
import org.openysm.showcase.molang.parser.ast.ExecutionScopeExpression;
import org.openysm.showcase.molang.parser.ast.Expression;
import org.openysm.showcase.molang.parser.ast.FloatExpression;
import org.openysm.showcase.molang.parser.ast.IdentifierExpression;
import org.openysm.showcase.molang.parser.ast.StatementExpression;
import org.openysm.showcase.molang.parser.ast.StringExpression;
import org.openysm.showcase.molang.parser.ast.StructAccessExpression;
import org.openysm.showcase.molang.parser.ast.TernaryConditionalExpression;
import org.openysm.showcase.molang.parser.ast.UnaryExpression;
import org.openysm.showcase.molang.parser.ast.VariableExpression;
import org.openysm.showcase.molang.runtime.Function;

import java.util.List;

/** Finds direct rendered bone reads in a resolved AST without evaluating it. */
final class RenderedPoseReads {
    private static final int MAX_DEPTH = 64;
    private static final int MAX_NODES = 1024;

    private int remainingNodes = MAX_NODES;

    private RenderedPoseReads() {}

    static boolean containsRead(List<Expression> expressions) {
        return new RenderedPoseReads().scanAll(expressions, 1);
    }

    private boolean scanAll(List<Expression> expressions, int depth) {
        if (expressions == null) {
            return true;
        }
        for (Expression expression : expressions) {
            if (scan(expression, depth)) {
                return true;
            }
        }
        return false;
    }

    private boolean scan(Expression expression, int depth) {
        if (depth > MAX_DEPTH || --this.remainingNodes < 0) {
            return true;
        }
        int childDepth = depth + 1;
        return switch (expression) {
            case FloatExpression ignored -> false;
            case StringExpression ignored -> false;
            case IdentifierExpression ignored -> false;
            case StatementExpression ignored -> false;
            case VariableExpression variable -> variable.getClass() != VariableExpression.class;
            case AssignableVariableExpression variable -> variable.getClass() != AssignableVariableExpression.class;
            case UnaryExpression unary -> scan(unary.expression(), childDepth);
            case BinaryExpression binary -> scan(binary.left(), childDepth) || scan(binary.right(), childDepth);
            case BinaryOperationExpression index -> index.getClass() != BinaryOperationExpression.class
                    || scan(index.getLeft(), childDepth) || scan(index.getRight(), childDepth);
            case TernaryConditionalExpression ternary -> scan(ternary.condition(), childDepth)
                    || scan(ternary.trueExpression(), childDepth) || scan(ternary.falseExpression(), childDepth);
            case StructAccessExpression struct -> struct.getClass() != StructAccessExpression.class
                    || scan(struct.left(), childDepth);
            case ExecutionScopeExpression scope -> scanAll(scope.expressions(), childDepth);
            case CallExpression call -> scanCall(call, childDepth);
            case null, default -> true;
        };
    }

    private boolean scanCall(CallExpression call, int depth) {
        if (call.function() instanceof BoneParamFunction) {
            return true;
        }
        // Loop bodies are call arguments too. Authored fn bodies are classified at bundle assembly.
        Function.ArgumentCollection arguments = call.arguments();
        if (arguments.getClass() != Function.ArgumentCollection.class) {
            return true;
        }
        for (int i = 0, size = arguments.size(); i < size; i++) {
            if (scan(arguments.getExpression(i), depth)) {
                return true;
            }
        }
        return false;
    }
}
