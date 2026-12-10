package org.openysm.showcase.mixin;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.event.CapabilityEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({ServerPlayer.class})
public abstract class ServerPlayerMixin {
    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z", at = @At("RETURN"))
    private void openysm_showcase$onStartRiding(Entity vehicle, boolean force, boolean sendEvent, CallbackInfoReturnable<Boolean> callback) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (callback.getReturnValueZ() && OpenYsmShowcase.isAvailable() && vehicle.getFirstPassenger() == player) {
            CapabilityEvent.syncVehicleModel(vehicle, player);
        }
    }
}