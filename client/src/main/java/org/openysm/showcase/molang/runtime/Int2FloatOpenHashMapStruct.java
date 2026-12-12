package org.openysm.showcase.molang.runtime;

import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.binding.ValueConversions;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;

import java.util.function.IntPredicate;

public class Int2FloatOpenHashMapStruct implements Struct {

    private final Int2FloatOpenHashMap properties;

    public Int2FloatOpenHashMapStruct(Int2FloatOpenHashMap properties) {
        this.properties = properties;
    }

    @Override
    public Object getProperty(int name) {
        return this.properties.containsKey(name) ? this.properties.get(name) : null;
    }

    @Override
    public void putProperty(int name, Object value) {
        this.properties.put(name, ValueConversions.asFloat(value));
    }

    public void merge(Int2FloatMap int2FloatMap) {
        this.properties.putAll(int2FloatMap);
    }

    public void removeProperty(int name) {
        this.properties.remove(name);
    }

    /** Updates only fields owned by a private local snapshot, leaving independently authored fields alone. */
    public void mergeLocalSnapshot(Int2FloatMap previous, Int2FloatMap current) {
        var oldKeys = previous.keySet().iterator();
        while (oldKeys.hasNext()) {
            int name = oldKeys.nextInt();
            if (!current.containsKey(name)) removeProperty(name);
        }
        for (var entry : Int2FloatMaps.fastIterable(current)) {
            int name = entry.getIntKey();
            float value = entry.getFloatValue();
            if (Float.floatToIntBits(value) != Float.floatToIntBits(previous.get(name)) || !previous.containsKey(name)) {
                this.properties.put(name, value);
            }
        }
    }

    private static final int MAX_PUBLISHED_FIELDS = 128;

    /** Merges a protocol-bounded snapshot (fewer than 128 fields), reclaiming only model-local entries if full. */
    public void mergePublishedSnapshot(Int2FloatMap changed, IntPredicate isSnapshotField) {
        if (changed.isEmpty()) return;
        if (size() + changed.size() > MAX_PUBLISHED_FIELDS) {
            int overflow = size() - MAX_PUBLISHED_FIELDS;
            for (var key : changed.keySet()) {
                if (!this.properties.containsKey(key.intValue())) overflow++;
            }
            var it = this.properties.keySet().iterator();
            while (overflow > 0 && it.hasNext()) {
                if (!isSnapshotField.test(it.nextInt())) {
                    it.remove();
                    overflow--;
                }
            }
        }
        this.properties.putAll(changed);
    }

    int size() {
        return properties.size();
    }

    void putPublishedProperty(int name, Object value) {
        if (size() < MAX_PUBLISHED_FIELDS || properties.containsKey(name)) {
            putProperty(name, value);
        }
    }

    @Override
    public Struct copy() {
        HashMapStruct hashMapStruct = new HashMapStruct(true);
        for (Int2FloatMap.Entry entry : this.properties.int2FloatEntrySet()) {
            hashMapStruct.putProperty(entry.getIntKey(), entry.getFloatValue());
        }
        return hashMapStruct;
    }

    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("roaming{");
        boolean z = true;
        for (Int2FloatMap.Entry entry : this.properties.int2FloatEntrySet()) {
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