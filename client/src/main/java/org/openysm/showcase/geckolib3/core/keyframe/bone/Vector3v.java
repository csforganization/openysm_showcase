package org.openysm.showcase.geckolib3.core.keyframe.bone;

import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.molang.value.FloatValue;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

public class Vector3v {
    private static final ThreadLocal<Map<ConstantKey, Vector3v>> CONSTANT_POOL = new ThreadLocal<>();
    // A dense clip may contain millions of unique samples. Retain common vectors, not
    // a second hash-table representation of the entire animation during assembly.
    private static final int MAX_POOLED_VECTORS = 65_536;

    private final float x;
    private final float y;
    private final float z;
    private final IValue[] expressions;

    public Vector3v(IValue x, IValue y, IValue z) {
        this(0.0f, 0.0f, 0.0f, x, y, z);
    }

    public Vector3v(float x, float y, float z) {
        this(x, y, z, null, null, null);
    }

    public static void beginConstantPooling() {
        CONSTANT_POOL.set(new HashMap<>());
    }

    public static void endConstantPooling() {
        CONSTANT_POOL.remove();
    }

    public static Vector3v constant(float x, float y, float z) {
        Map<ConstantKey, Vector3v> pool = CONSTANT_POOL.get();
        if (pool == null) return new Vector3v(x, y, z);
        ConstantKey key = new ConstantKey(Float.floatToIntBits(x), Float.floatToIntBits(y), Float.floatToIntBits(z));
        if (pool.size() >= MAX_POOLED_VECTORS) {
            Vector3v existing = pool.get(key);
            return existing != null ? existing : new Vector3v(x, y, z);
        }
        return pool.computeIfAbsent(key, ignored -> new Vector3v(x, y, z));
    }

    public Vector3v(float x, float y, float z, IValue xExpression, IValue yExpression, IValue zExpression) {
        this.x = xExpression instanceof FloatValue value ? value.value() : x;
        this.y = yExpression instanceof FloatValue value ? value.value() : y;
        this.z = zExpression instanceof FloatValue value ? value.value() : z;

        IValue resolvedX = xExpression instanceof FloatValue ? null : xExpression;
        IValue resolvedY = yExpression instanceof FloatValue ? null : yExpression;
        IValue resolvedZ = zExpression instanceof FloatValue ? null : zExpression;
        this.expressions = resolvedX == null && resolvedY == null && resolvedZ == null ? null : new IValue[]{resolvedX, resolvedY, resolvedZ};

    }

    public Vector3f eval(ExpressionEvaluator<?> evaluator) {
        return eval(evaluator, new Vector3f());
    }

    public Vector3f eval(ExpressionEvaluator<?> evaluator, Vector3f target) {
        if (expressions == null) {
            return target.set(x, y, z);
        }
        return target.set(
                expressions[0] == null ? x : expressions[0].evalAsFloat(evaluator),
                expressions[1] == null ? y : expressions[1].evalAsFloat(evaluator),
                expressions[2] == null ? z : expressions[2].evalAsFloat(evaluator)
        );
    }

    boolean sameConstant(Vector3v other) {
        return expressions == null && other.expressions == null && x == other.x && y == other.y && z == other.z;
    }

    int zeroAxes() {
        int mask = 0;
        if (x == 0 && (expressions == null || expressions[0] == null)) mask |= 1;
        if (y == 0 && (expressions == null || expressions[1] == null)) mask |= 2;
        if (z == 0 && (expressions == null || expressions[2] == null)) mask |= 4;
        return mask;
    }

    private record ConstantKey(int x, int y, int z) {
    }
}
