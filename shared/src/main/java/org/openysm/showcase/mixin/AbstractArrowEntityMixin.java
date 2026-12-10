package org.openysm.showcase.mixin;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.util.accessors.ProjectileStateAccessor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({AbstractArrow.class})
public abstract class AbstractArrowEntityMixin implements ProjectileStateAccessor {

    @Unique
    private String ownerMainHandItem = StringPool.EMPTY;

    @Shadow
    protected int inGroundTime;

    @Shadow
    protected abstract boolean isInGround();

    @Override
    @Unique
    public boolean openysm_showcase$isArrowInGround() {
        return this.isInGround();
    }

    @Override
    @Unique
    public int openysm_showcase$getInGroundTime() {
        return this.inGroundTime;
    }

    @Override
    @Unique
    public String openysm_showcase$getOwnerItemId() {
        return this.ownerMainHandItem;
    }

    @Inject(at = {@At("RETURN")}, method = {"setOwner(Lnet/minecraft/world/entity/Entity;)V"})
    private void onSetOwner(Entity entity, CallbackInfo callbackInfo) {
        Identifier key;
        if (OpenYsmShowcase.isAvailable() && (entity instanceof LivingEntity) && (key = BuiltInRegistries.ITEM.getKey(((LivingEntity) entity).getMainHandItem().getItem())) != null) {
            this.ownerMainHandItem = key.toString();
        }
    }
}
