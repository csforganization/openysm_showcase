package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.renderer.CustomVehicleRenderer;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CustomVehicleRenderer.class)
abstract class CartCutoverMixin {
    @Inject(method = "renderVehicle", at = @At("RETURN"))
    private static void observe(Entity entity, EntityRenderState state, float yaw, float tick, PoseStack pose,
                                SubmitNodeCollector collector, int light, CallbackInfoReturnable<Boolean> result) {
        if (entity instanceof AbstractMinecart) {
            WireTap.attachmentDraw(entity.getId(), result.getReturnValue(), VehicleCapability.get(entity).orElse(null));
        }
    }
}
