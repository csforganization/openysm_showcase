package org.openysm.showcase.fabric.mixin.client;

import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
import org.openysm.showcase.client.renderer.HandItemRenderer;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public class HandBackgroundMixin {
    @Inject(method = "submitHandsWithItems", at = @At("HEAD"))
    private void openysm_showcase$submitFirstPersonBackground(float partialTick, PoseStack poses, SubmitNodeCollector collector,
                                                 LocalPlayer player, int light, CallbackInfo ci) {
        RenderFirstPlayerBackground.resetFrame();
        RenderFirstPlayerBackground.onRenderHand(poses, collector, light, partialTick);
    }

    @WrapWithCondition(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"))
    private boolean openysm_showcase$submitAuthoredItem(ItemInHandRenderer renderer, LivingEntity player, ItemStack stack,
                                                       ItemDisplayContext context, PoseStack poses,
                                                       SubmitNodeCollector collector, int light) {
        return !HandItemRenderer.submitAuthoredItem(player, stack, context, poses, collector, light);
    }
}
