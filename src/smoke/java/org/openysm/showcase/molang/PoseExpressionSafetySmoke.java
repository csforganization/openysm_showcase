package org.openysm.showcase.molang;

import org.openysm.showcase.geckolib3.core.molang.binding.PrimaryBinding;
import org.openysm.showcase.geckolib3.core.molang.builtin.MathBinding;
import org.openysm.showcase.geckolib3.core.molang.builtin.QueryBinding;
import org.openysm.showcase.geckolib3.core.molang.builtin.math.Sin;
import org.openysm.showcase.geckolib3.core.molang.value.FloatValue;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.molang.value.MolangValue;
import org.openysm.showcase.geckolib3.core.molang.value.RotationValue;
import org.openysm.showcase.molang.parser.MolangParser;
import org.openysm.showcase.molang.parser.ast.BinaryExpression;
import org.openysm.showcase.molang.parser.ast.Expression;
import org.openysm.showcase.molang.parser.ast.FloatExpression;
import org.openysm.showcase.molang.runtime.AssignableVariable;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.ExpressionEvaluatorImpl;
import org.openysm.showcase.molang.runtime.binding.ObjectBinding;
import org.openysm.showcase.molang.runtime.Variable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class PoseExpressionSafetySmoke {
    public static void main(String[] args) throws Exception {
        require(FloatValue.ONE.canSkipPoseEvaluation(), "FloatValue is skippable");
        IValue unknown = evaluator -> { throw new AssertionError("classification must not evaluate"); };
        require(!unknown.canSkipPoseEvaluation(), "unknown IValue is not skippable");

        AtomicInteger writes = new AtomicInteger();
        AssignableVariable state = new AssignableVariable() {
            @Override
            public Object evaluate(ExecutionContext<?> context) { return 0.0f; }

            @Override
            public void assign(ExecutionContext<?> context, Object value) { writes.incrementAndGet(); }
        };
        ObjectBinding bindings = new PrimaryBinding(Map.of("state", state));
        for (String source : List.of("22", "-(4 * 6) + 2 / 3", "1 > 2 ? math.pi : math.abs(-4)",
                "math.sin(q.anim_time * 220 + 6)", "math.sin(query.anim_time * 220 + 6)")) {
            check(source, bindings, true);
            require(new MolangValue(MolangParser.parsePublishedExpressions(source, bindings), false, true)
                    .canSkipPoseEvaluation(), "published expression: " + source);
        }
        for (String source : List.of("state = 3", "state", "0 ? (state = 1) : 3", "0 && (state = 1)",
                "math.random(0, 1)", "math.sin(math.die_roll(2, 0, 1))", "math.randomi(1, 5)",
                "q.debug_output('test')", "q.life_time", "(q.anim_time).field", "q.anim_time[0]",
                "1 -> 2", "1;2;", "{ 1; }", "return 1;")) {
            check(source, bindings, false);
        }
        require(!new MolangValue(MolangParser.parseExpressions("1", bindings), true).canSkipPoseEvaluation(),
                "script flag alone requires evaluation");

        MolangValue nestedWrite = check("math.sin(state = 90)", bindings, false);
        require(!new RotationValue(nestedWrite, true).canSkipPoseEvaluation(), "rotation conversion must preserve writes");
        require(new RotationValue(check("math.sin(q.anim_time * 220 + 6)", bindings, true), false).canSkipPoseEvaluation(),
                "rotation conversion does not make a deterministic expression effectful");
        require(writes.get() == 0, "classification did not execute assignment");
        require(nestedWrite.evalAsFloat(new ExpressionEvaluatorImpl<>(null)) == 1 && writes.get() == 1,
                "ordinary evaluation still runs the nested assignment");

        Variable fakeQuery = context -> { throw new AssertionError("classification must not evaluate"); };
        Sin fakeSin = new Sin() {
            @Override
            public Object evaluate(ExecutionContext<?> context, ArgumentCollection arguments) {
                throw new AssertionError("classification must not evaluate");
            }
        };
        ObjectBinding fakeQueryBinding = name -> name.equals("q")
                ? (ObjectBinding) key -> fakeQuery : bindings.getProperty(name);
        ObjectBinding fakeMathBinding = name -> name.equals("math")
                ? (ObjectBinding) key -> fakeSin : bindings.getProperty(name);
        check("math.sin(q.anim_time * 220 + 6)", fakeQueryBinding, false);
        check("math.sin(q.anim_time * 220 + 6)", fakeMathBinding, false);
        ObjectBinding aliases = name -> switch (name) {
            case "different_math_name" -> MathBinding.INSTANCE;
            case "different_query_name" -> QueryBinding.INSTANCE;
            default -> null;
        };
        check("different_math_name.sin(different_query_name.anim_time)", aliases, true);

        Expression deep = FloatExpression.ONE;
        for (int i = 0; i < 63; i++) deep = plus(deep, FloatExpression.ONE);
        require(value(deep).canSkipPoseEvaluation(), "depth 64 is skippable");
        require(!value(plus(deep, FloatExpression.ONE)).canSkipPoseEvaluation(), "depth 65 is not skippable");
        for (int i = 0; i < 50_000; i++) deep = plus(deep, FloatExpression.ONE);
        require(!value(deep).canSkipPoseEvaluation(), "deep AST fails closed without stack overflow");

        Expression wide = FloatExpression.ONE;
        for (int i = 0; i < 11; i++) wide = plus(wide, wide);
        require(!value(wide).canSkipPoseEvaluation(), "classification also bounds total AST work");
    }

    private static MolangValue check(String source, ObjectBinding bindings, boolean expected) throws Exception {
        var value = new MolangValue(MolangParser.parseExpressions(source, bindings), false);
        require(value.canSkipPoseEvaluation() == expected, "classification: " + source);
        require(value.canSkipPoseEvaluation() == expected, "cached classification: " + source);
        return value;
    }

    private static Expression plus(Expression left, Expression right) {
        return new BinaryExpression(BinaryExpression.Op.ADD, left, right);
    }

    private static MolangValue value(Expression expression) {
        return new MolangValue(List.of(expression), false);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
