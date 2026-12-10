package org.openysm.showcase.capability.fabric.client;

import org.openysm.showcase.capability.ProjectileCapability;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class ProjectileCapabilityClientStore {

    private static final ConcurrentMap<UUID, ProjectileCapability> STORE = new ConcurrentHashMap<>();

    private ProjectileCapabilityClientStore() {
    }

    public static Optional<ProjectileCapability> get(Projectile projectile) {
        return Optional.of(STORE.compute(projectile.getUUID(), (uuid, existing) ->
                existing != null && existing.getEntity() == projectile ? existing : new ProjectileCapability(projectile)));
    }

    public static void prune(@Nullable Level level) {
        STORE.values().removeIf(cap -> cap.getEntity().isRemoved() || cap.getEntity().level() != level);
    }

    public static void clear() {
        STORE.clear();
    }
}
