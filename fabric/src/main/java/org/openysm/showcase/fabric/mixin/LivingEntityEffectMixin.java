package org.openysm.showcase.fabric.mixin;

import org.openysm.showcase.client.event.MobEffectEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;

@Mixin(LivingEntity.class)
public abstract class LivingEntityEffectMixin {

    @Inject(method = "onEffectAdded", at = @At("TAIL"))
    private void openysm_showcase$onEffectAdded(MobEffectInstance instance, Entity source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        MobEffectEvent.onEffectAdded(self, instance.getEffect(), instance.getAmplifier());
    }

    @Inject(method = "onEffectsRemoved", at = @At("HEAD"))
    private void openysm_showcase$onEffectsRemoved(Collection<MobEffectInstance> instances, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        for (MobEffectInstance instance : instances) {
            MobEffectEvent.onEffectRemoved(self, instance.getEffect());
        }
    }
}
