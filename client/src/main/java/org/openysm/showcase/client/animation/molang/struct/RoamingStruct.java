package org.openysm.showcase.client.animation.molang.struct;

import org.openysm.showcase.client.animation.molang.struct.RoamingSyncBatch;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.HashMapStruct;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.molang.runtime.binding.ValueConversions;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class RoamingStruct implements Struct {

    public static final int MAX_VARS = 64;

    public static final int MAX_VAR_NAME_LENGTH = 32;

    private final Int2FloatOpenHashMap floatVars;

    private final IntOpenHashSet varNames;

    private final int modelHashId;

    private RoamingSyncBatch pendingBoneData;

    private boolean dirty = false;
    private boolean suppressPending;
    private BiConsumer<Integer, Float> stateSink;

    public RoamingStruct(int i, Int2FloatOpenHashMap int2FloatOpenHashMap) {
        this.pendingBoneData = new RoamingSyncBatch(i, 4);
        this.floatVars = int2FloatOpenHashMap;
        this.varNames = new IntOpenHashSet(int2FloatOpenHashMap.keySet());
        this.modelHashId = i;
    }

    @Override
    public Object getProperty(int i) {
        // MoLang's ?? distinguishes an unset field from an explicitly stored zero.
        return this.floatVars.containsKey(i) ? this.floatVars.get(i) : null;
    }

    @Override
    public void putProperty(int name, Object value) {
        float f = ValueConversions.asFloat(value);
        if (!Float.isFinite(f)) return;
        if (this.stateSink != null) this.stateSink.accept(name, f);
        boolean present = this.floatVars.containsKey(name);
        if (f == this.floatVars.put(name, f) && present) {
            return;
        }
        this.varNames.add(name);
        if (this.suppressPending || this.varNames.size() > MAX_VARS) {
            return;
        }
        this.pendingBoneData.changedVariables().put(name, f);
        this.dirty = true;
    }

    /** Published models may change the shared holder only in a bounded state evaluation. */
    public void putCapturedProperty(int name, Object value) {
        if (!suppressPending || !(value instanceof Number || value instanceof Boolean)
                || !varNames.contains(name) && varNames.size() >= MAX_VARS) return;
        putProperty(name, value);
    }

    public Object evaluateStateWrite(Supplier<Object> evaluate, BiConsumer<Integer, Float> sink) {
        boolean previousSuppress = this.suppressPending;
        var previousSink = this.stateSink;
        this.suppressPending = true;
        this.stateSink = sink;
        try {
            return evaluate.get();
        } finally {
            this.stateSink = previousSink;
            this.suppressPending = previousSuppress;
        }
    }

    public void restoreValues(Int2FloatMap snapshot) {
        this.floatVars.putAll(snapshot);
        this.varNames.addAll(snapshot.keySet());
    }

    /** Caller samples on the client thread before submitting the model's animation worker. */
    public Int2FloatMap snapshotLocalValues() {
        if (this.floatVars.isEmpty()) return Int2FloatMaps.EMPTY_MAP;
        var snapshot = new Int2FloatOpenHashMap(this.floatVars.size());
        for (var entry : Int2FloatMaps.fastIterable(this.floatVars)) {
            float value = entry.getFloatValue();
            if (Float.isFinite(value)) snapshot.put(entry.getIntKey(), value);
        }
        return Int2FloatMaps.unmodifiable(snapshot);
    }

    @Override
    public Struct copy() {
        HashMapStruct mapStruct = new HashMapStruct(true);
        ObjectIterator<Int2FloatMap.Entry> it = this.floatVars.int2FloatEntrySet().iterator();
        while (it.hasNext()) {
            Int2FloatMap.Entry entry = it.next();
            mapStruct.putProperty(entry.getIntKey(), Float.valueOf(entry.getFloatValue()));
        }
        return mapStruct;
    }

    public boolean hasPendingChanges() {
        return this.dirty;
    }

    public RoamingSyncBatch consumePendingBoneData() {
        RoamingSyncBatch syncBatch = this.pendingBoneData;
        this.pendingBoneData = new RoamingSyncBatch(this.modelHashId, syncBatch.changedVariables().size());
        this.dirty = false;
        return syncBatch;
    }

    public void forEachVar(Consumer<String> consumer) {
        IntIterator it = this.varNames.iterator();
        while (it.hasNext()) {
            String str = StringPool.getString(it.next().intValue());
            if (str != null) {
                consumer.accept(str);
            }
        }
    }

    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("roaming{");
        boolean z = true;
        ObjectIterator<Int2FloatMap.Entry> it = this.floatVars.int2FloatEntrySet().iterator();
        while (it.hasNext()) {
            Int2FloatMap.Entry entry = it.next();
            if (!z) {
                sb.append(", ");
            }
            z = false;
            sb.append(String.format("%s=%s", StringPool.getString(entry.getIntKey()), Float.valueOf(entry.getFloatValue())));
        }
        sb.append("}");
        return sb.toString();
    }
}