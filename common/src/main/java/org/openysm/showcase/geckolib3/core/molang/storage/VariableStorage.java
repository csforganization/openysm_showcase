package org.openysm.showcase.geckolib3.core.molang.storage;

import org.openysm.showcase.geckolib3.core.molang.util.PooledStringHashMap;
import org.openysm.showcase.geckolib3.core.molang.util.PooledStringHashSet;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import it.unimi.dsi.fastutil.ints.IntIterator;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class VariableStorage implements IScopedVariableStorage, IForeignVariableStorage {

    private static final int SCOPED_INIT_CAPACITY = 16;

    private final TempVariableStorage localVariables = new TempVariableStorage();

    private final PooledStringHashMap<VariableValueHolder> scopedMap = new PooledStringHashMap<>(SCOPED_INIT_CAPACITY);

    private PooledStringHashMap<VariableValueHolder> publicMap = new PooledStringHashMap<>();
    private BiConsumer<Integer, Float> scalarSink;

    @Override
    public Object getScoped(int name) {
        VariableValueHolder valueHolder = scopedMap.computeIfAbsent(name, n -> new VariableValueHolder());
        return valueHolder.value;
    }

    @Override
    public void setScoped(int name, Object value) {
        VariableValueHolder valueHolder = scopedMap.computeIfAbsent(name, n -> new VariableValueHolder());
        valueHolder.value = value;
        if (scalarSink != null) {
            if (value instanceof Number number) scalarSink.accept(name, number.floatValue());
            else if (value instanceof Boolean flag) scalarSink.accept(name, flag ? 1f : 0f);
        }
    }

    public Object captureScalarWrites(Supplier<Object> evaluate, BiConsumer<Integer, Float> sink) {
        var prior = scalarSink;
        scalarSink = sink;
        try {
            return evaluate.get();
        } finally {
            scalarSink = prior;
        }
    }

    @Override
    public Object getPublic(int name) {
        VariableValueHolder valueHolder = publicMap.get(name);
        if (valueHolder != null) {
            return valueHolder.value;
        } else {
            return null;
        }
    }

    public TempVariableStorage getLocalVariables() {
        return this.localVariables;
    }

    // 注意this.publicMap线程安全
    public void initialize(@Nullable PooledStringHashSet publicVariableNames) {
        this.scopedMap.clear();

        if (publicVariableNames != null && !publicVariableNames.isEmpty()) {
            PooledStringHashMap<VariableValueHolder> newPublicMap = new PooledStringHashMap<>(publicVariableNames.size());
            for (int publicVariableName : publicVariableNames) {
                VariableValueHolder value = new VariableValueHolder();
                this.scopedMap.put(publicVariableName, value);
                newPublicMap.put(publicVariableName, value);
            }
            this.publicMap = newPublicMap;
        } else {
            this.publicMap = new PooledStringHashMap<>(0);
        }
    }

    public void forEachPropertyName(Consumer<String> consumer) {
        IntIterator it = this.scopedMap.keySet().iterator();
        while (it.hasNext()) {
            consumer.accept(StringPool.getString(it.next().intValue()));
        }
    }

    private static class VariableValueHolder {
        public Object value = null;
    }
}