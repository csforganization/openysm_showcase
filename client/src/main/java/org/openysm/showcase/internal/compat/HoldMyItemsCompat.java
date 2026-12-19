package org.openysm.showcase.internal.compat;

import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.GeneralConfig;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Optional HMI 6 integration. Its in-game toggle can change without a resource reload. */
public final class HoldMyItemsCompat {
    public static final boolean LOADED = FabricLoader.getInstance().isModLoaded("hmi_animations")
            || FabricLoader.getInstance().isModLoaded("holdmyitems");
    private static final MethodHandle ENABLED = LOADED ? findEnabled() : null;

    private HoldMyItemsCompat() {}

    private static @Nullable MethodHandle findEnabled() {
        try {
            var config = Class.forName("com.holdmylua.source.config.HmiConfig", false, HoldMyItemsCompat.class.getClassLoader());
            var lookup = MethodHandles.publicLookup();
            return MethodHandles.filterReturnValue(lookup.findStatic(config, "get", MethodType.methodType(config)),
                    lookup.findGetter(config, "enabled", boolean.class));
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] HMI configuration unavailable; retaining world-space effects", unavailable);
            return null;
        }
    }

    public static boolean enabled() {
        if (ENABLED == null || GeneralConfig.DISABLE_EXTERNAL_FP_ANIM.get()) return false;
        try {
            return (boolean) ENABLED.invokeExact();
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
            return false;
        }
    }
}
