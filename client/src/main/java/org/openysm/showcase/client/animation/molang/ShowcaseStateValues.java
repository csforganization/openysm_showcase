package org.openysm.showcase.client.animation.molang;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.storage.VariableStorage;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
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
        Object result;
        if (roaming instanceof RoamingStruct struct) {
            result = struct.evaluateStateWrite(capture, publish == null ? null : (name, value) -> put(writes, ROAMING_PREFIX, name, value));
        } else if (roaming instanceof InstanceRoaming instance) {
            var previous = instance.capture;
            instance.capture = publish == null ? null : writes;
            try {
                result = capture.get();
            } finally {
                instance.capture = previous;
            }
        } else result = capture.get();
        if (!writes.isEmpty()) publish.accept(Map.copyOf(writes));
        return result;
    }

    /** Remote-player semantics, with explicit editor actions captured separately from ordinary animation. */
    public static final class InstanceRoaming extends Int2FloatOpenHashMapStruct {
        private Map<String, Object> capture;

        public InstanceRoaming() { super(new Int2FloatOpenHashMap()); }

        @Override public void putProperty(int name, Object value) {
            if (!(value instanceof Number || value instanceof Boolean)) return;
            if (value instanceof Number n && !Float.isFinite(n.floatValue())) return;
            super.putProperty(name, value);
            if (capture != null) put(capture, ROAMING_PREFIX, name, getProperty(name));
        }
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

    /** Updates snapshot-owned fields without replacing values written by the model on this client. */
    public static void updateRoaming(Int2FloatOpenHashMapStruct holder, Map<String, ?> previous,
                                     Map<String, ?> current, Int2FloatMap changes) {
        for (String key : previous.keySet()) {
            if (key.startsWith(ROAMING_PREFIX) && !current.containsKey(key)) {
                int name = StringPool.getName(key.substring(ROAMING_PREFIX.length()));
                if (name != StringPool.NONE) holder.removeProperty(name);
            }
        }
        holder.mergePublishedSnapshot(changes,
                name -> current.containsKey(ROAMING_PREFIX + StringPool.getString(name)));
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
