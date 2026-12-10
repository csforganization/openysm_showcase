package org.openysm.showcase.capability;

import org.openysm.showcase.capability.fabric.ProjectileModelCapabilityImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;

import org.openysm.showcase.model.format.AttachmentModelState;

import java.util.Optional;

public final class ProjectileModelCapability extends AttachmentModelState {

    public static Optional<ProjectileModelCapability> get(Entity entity) {
        return ProjectileModelCapabilityImpl.get(entity);
    }

    public static Optional<ProjectileModelCapability> get(Projectile projectile) {
        return ProjectileModelCapabilityImpl.get(projectile);
    }
}
