package org.openysm.showcase.model;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Optional bridge for legacy V1 behavior in a co-installed client and integrated server. */
public final class IntegratedHostPolicy {
    public interface Provider {
        boolean clientOnly();
        boolean isLocalHost(UUID player);
    }

    private static volatile Provider provider;
    private static volatile BooleanSupplier legacyFormRelay;

    private IntegratedHostPolicy() {}

    public static void install(Provider value) {
        provider = value;
    }

    /** Installed by the optional server entrypoint; sampled at use, after both entrypoints ran. */
    public static void installLegacyFormRelay(BooleanSupplier value) {
        legacyFormRelay = value;
    }

    public static boolean legacyFormRelayAllowed() {
        var current = legacyFormRelay;
        return current != null && current.getAsBoolean();
    }

    public static boolean clientOnly() {
        var current = provider;
        return current != null && current.clientOnly();
    }

    public static boolean isLocalHost(UUID player) {
        var current = provider;
        return current != null && current.isLocalHost(player);
    }
}
