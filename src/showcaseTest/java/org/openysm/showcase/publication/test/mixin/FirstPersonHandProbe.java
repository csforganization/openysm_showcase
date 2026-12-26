package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.HandItemRenderer;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.FirstPersonProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = HandItemRenderer.class, remap = false)
abstract class FirstPersonHandProbe {
    @Inject(method = "beginWorldFrame", at = @At("HEAD"))
    private void begin(CallbackInfo ci) {
        FirstPersonProbe.worldFrame();
    }

    @Inject(method = "prepareItemsAndEffects", at = @At("HEAD"))
    private void pose(LocalPlayer player, PlayerCapability cap, AnimatedGeoModel model, FirstPersonVisibility visibility,
                      Identifier texture, RenderType material, CallbackInfoReturnable<GeoModel> cir) {
        FirstPersonProbe.pose(visibility);
    }

    @Inject(method = "renderHandItem", at = @At("RETURN"))
    private void draw(LocalPlayer player, PlayerCapability capability, HumanoidArm arm, PoseStack poses,
                      SubmitNodeCollector collector, int light, float partialTick, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) FirstPersonProbe.draw("arm-" + arm);
    }

    // Ordinal zero is additive HMI FX. Count only the actual replacement draw.
    @Inject(method = "submitHeldItem", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lorg/openysm/showcase/client/renderer/HandItemRenderer;submitMesh("
                    + "Lorg/openysm/showcase/client/renderer/HandItemRenderer$HeldItems;"
                    + "Lorg/openysm/showcase/client/renderer/HandItemRenderer$HeldItem;"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"))
    private void replacement(LocalPlayer player, ItemStack stack, ItemDisplayContext ctx, PoseStack poses,
                      SubmitNodeCollector collector, int light, CallbackInfoReturnable<Boolean> cir) {
        FirstPersonProbe.item("own", ctx, stack);
    }
}
