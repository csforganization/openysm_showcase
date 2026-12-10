package org.openysm.showcase.client.animation.molang;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.storage.VariableStorage;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.publication.LookProtocol;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Captures authored writes during a bounded evaluation and restores snapshots as plain data. */
public record ShowcaseStateValues(Int2FloatOpenHashMap roaming, Map<Integer, Object> flat) {
    private static final String ROAMING_PREFIX = "v.roaming.";

    public static Object evaluate(ExpressionEvaluator<?> evaluator, Supplier<Object> expression,
                                  Consumer<Map<String, Object>> publish) {
        if (!(evaluator.entity() instanceof IContext<?> context)
                || !(context.scopedStorage() instanceof VariableStorage storage)) return expression.get();
        var writes = new LinkedHashMap<String, Object>();
        Supplier<Object> capture = publish == null ? expression : () -> storage.captureStateWrites(expression,
                (name, value) -> put(writes, "v.", name, value));
        int roamingKey = StringPool.getName("roaming");
        Object roaming = roamingKey == StringPool.NONE ? null : storage.getScoped(roamingKey);
        Object result = roaming instanceof RoamingStruct struct
                ? struct.evaluateStateWrite(capture, publish == null ? null : (name, value) -> put(writes, ROAMING_PREFIX, name, value))
                : capture.get();
        if (!writes.isEmpty()) publish.accept(Map.copyOf(writes));
        return result;
    }

    public static boolean canStartSelected(LookProtocol.Playback state, long clock) {
        return state.playing(clock) || state.held(clock) || !state.action().isEmpty()
                && state.end() > state.start() && selectedSeek(state, clock) < 0;
    }

    /** Near-start delivery plays time-zero events. Any catch-up skips through the sampled tick. */
    public static long selectedSeek(LookProtocol.Playback state, long clock) {
        long elapsed = Math.max(0, clock - state.start());
        return state.resumed() || elapsed > 2 || state.held(clock) ? elapsed : -1;
    }

    private static void put(Map<String, Object> writes, String prefix, int name, Object value) {
        if (value instanceof org.openysm.showcase.molang.parser.ast.StringExpression literal) value = literal.getName();
        else if (value instanceof Boolean flag) value = flag ? 1.0f : 0.0f;
        String field = StringPool.getString(name);
        if (field == null) return;
        String key = prefix + field;
        if (LookProtocol.validStateValue(key, value) && (writes.size() < LookProtocol.MAX_VALUES || writes.containsKey(key))) {
            writes.put(key, value);
        }
    }

    public static ShowcaseStateValues changed(Map<String, ?> previous, Map<String, ?> current) {
        var values = new ShowcaseStateValues(new Int2FloatOpenHashMap(), new LinkedHashMap<>());
        current.forEach((key, value) -> {
            if (Objects.equals(previous.get(key), value) || !LookProtocol.validStateValue(key, value)) return;
            boolean isRoaming = key.startsWith(ROAMING_PREFIX);
            int name = StringPool.getName(key.substring(isRoaming ? ROAMING_PREFIX.length() : 2));
            if (name == StringPool.NONE) return;
            if (isRoaming && value instanceof Number number) values.roaming.put(name, number.floatValue());
            else if (!isRoaming) values.flat.put(name, value);
        });
        return values;
    }
}
