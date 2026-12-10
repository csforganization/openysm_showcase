package org.openysm.showcase.capability.fabric.client;

import org.openysm.showcase.capability.VehicleCapability;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class VehicleCapabilityClientStore {

    private static final ConcurrentMap<UUID, VehicleCapability> STORE = new ConcurrentHashMap<>();

    private VehicleCapabilityClientStore() {
    }

    public static Optional<VehicleCapability> get(Entity entity) {
        return Optional.of(STORE.compute(entity.getUUID(), (uuid, existing) ->
                existing != null && existing.getEntity() == entity ? existing : new VehicleCapability(entity)));
    }

    public static void prune(@Nullable Level level) {
        STORE.values().removeIf(cap -> cap.getEntity().isRemoved() || cap.getEntity().level() != level);
    }

    public static void clear() {
        STORE.clear();
    }
}
