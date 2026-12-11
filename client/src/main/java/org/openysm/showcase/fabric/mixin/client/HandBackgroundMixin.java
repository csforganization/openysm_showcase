package org.openysm.showcase.fabric.mixin.client;

import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
import org.openysm.showcase.client.renderer.RendererManager;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandRenderer.class)
public class HandBackgroundMixin {
    @WrapMethod(method = "submitHandsWithItems")
    private void openysm_showcase$submitHandPass(float partialTick, PoseStack poses, SubmitNodeCollector collector,
                                                LocalPlayer player, int light, Operation<Void> original) {
        var renderer = RendererManager.getHandRenderer();
        if (renderer == null) {
            original.call(partialTick, poses, collector, player, light);
            return;
        }
        renderer.beginHandPass();
        try {
            RenderFirstPlayerBackground.onRenderHand(poses, collector, light, partialTick);
            original.call(partialTick, poses, collector, player, light);
        } finally {
            renderer.endHandPass();
        }
    }

    // Only replace the item submission. Vanilla decides when to draw arms (e.g. maps and the empty hand).
    @WrapWithCondition(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"))
    private boolean openysm_showcase$submitOverlayItem(ItemInHandRenderer renderer, LivingEntity entity, ItemStack stack,
                                                       ItemDisplayContext context, PoseStack poses,
                                                       SubmitNodeCollector collector, int light) {
        if (!(entity instanceof LocalPlayer player) || !context.firstPerson()) return true;
        var hands = RendererManager.getHandRenderer();
        return hands == null || !hands.submitHeldItem(player, stack, context, poses, collector, light);
    }
}
