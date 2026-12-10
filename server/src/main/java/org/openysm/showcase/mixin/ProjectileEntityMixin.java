package org.openysm.showcase.mixin;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.event.CapabilityEvent;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Objects;

@Mixin(Projectile.class)
public class ProjectileEntityMixin {
    @Shadow private EntityReference<Entity> owner;

    @WrapMethod(method = "setOwner(Lnet/minecraft/world/entity/EntityReference;)V")
    private void openysm_showcase$syncOwnerChange(EntityReference<Entity> newOwner, Operation<Void> original) {
        Projectile projectile = (Projectile) (Object) this;
        if (!OpenYsmShowcase.isAvailable() || projectile.level().isClientSide() || Objects.equals(this.owner, newOwner)) {
            original.call(newOwner);
            return;
        }
        Entity previousOwner = projectile.getOwner();
        boolean hadUnresolvedOwner = previousOwner == null && this.owner != null;
        original.call(newOwner);
        CapabilityEvent.onProjectileOwnerChanged(projectile, previousOwner, hadUnresolvedOwner);
    }
}