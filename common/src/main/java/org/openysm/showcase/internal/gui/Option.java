package org.openysm.showcase.internal.gui;

import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class Option<T> {
    private final String translationKey;
    private final Supplier<T> getter;
    private final Consumer<T> setter;
    private T pending;
    private boolean dirty;

    public Option(String translationKey, Supplier<T> getter, Consumer<T> setter) {
        this.translationKey = translationKey;
        this.getter = getter;
        this.setter = setter;
        this.pending = getter.get();
    }

    public static Option<Boolean> ofBoolean(String key, ModConfigSpec.BooleanValue cfg) {
        return new Option<>(key, cfg::get, cfg::set);
    }

    public static Option<Double> ofDouble(String key, ModConfigSpec.DoubleValue cfg) {
        return new Option<>(key, cfg::get, cfg::set);
    }

    public static <E extends Enum<E>> Option<E> ofEnum(String key, ModConfigSpec.EnumValue<E> cfg) {
        return new Option<>(key, cfg::get, cfg::set);
    }

    public Component getLabel() {
        return Component.translatable("gui.openysm_showcase.config." + translationKey);
    }

    public Component getDescription() {
        String descKey = "gui.openysm_showcase.config." + translationKey + ".desc";
        return Component.translatable(descKey);
    }

    public T get() {
        return pending;
    }

    public void setPending(T value) {
        this.pending = value;
        this.dirty = !Objects.equals(value, getter.get());
    }

    public boolean isDirty() {
        return dirty;
    }

    public void apply() {
        if (dirty) {
            writePending();
            dirty = false;
        }
    }

    /** Commit the dirty options backed by one config spec, without discarding drafts on failure. */
    public static void applyAndSave(List<Option<?>> options, Runnable save) {
        List<Option<?>> changed = options.stream().filter(Option::isDirty).toList();
        if (changed.isEmpty()) return;

        List<Runnable> rollback = changed.stream().map(Option::restorePoint).toList();
        try {
            changed.forEach(Option::writePending);
            save.run();
        } catch (RuntimeException failure) {
            for (Runnable restore : rollback) {
                try {
                    restore.run();
                } catch (RuntimeException restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            }
            throw failure;
        }
        changed.forEach(option -> option.dirty = false);
    }

    private void writePending() {
        setter.accept(pending);
    }

    private Runnable restorePoint() {
        T previous = getter.get();
        return () -> setter.accept(previous);
    }

    public void undo() {
        this.pending = getter.get();
        this.dirty = false;
    }
}
