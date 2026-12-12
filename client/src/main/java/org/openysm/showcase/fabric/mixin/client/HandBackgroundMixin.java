package org.openysm.showcase.fabric.mixin.client;

import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
import org.openysm.showcase.client.renderer.RendererManager;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import org.openysm.showcase.internal.compat.HoldMyItemsCompat;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public class HandBackgroundMixin {
    @Unique private PoseStack openysm_showcase$handPoses;
    @Unique private SubmitNodeCollector openysm_showcase$handCollector;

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
            openysm_showcase$handPoses = poses;
            openysm_showcase$handCollector = collector;
            original.call(partialTick, poses, collector, player, light);
        } finally {
            openysm_showcase$handPoses = null;
            openysm_showcase$handCollector = null;
            renderer.endHandPass();
        }
    }

    // HMI bypasses submitArmWithItem and calls renderItem with its animated pose and third-person
    // display context. Only reinterpret the hand side inside this renderer's actual first-person pass.
    @Inject(method = "renderItem", at = @At("HEAD"), cancellable = true)
    private void openysm_showcase$submitOverlayItem(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                                    PoseStack poses, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (poses != openysm_showcase$handPoses || collector != openysm_showcase$handCollector
                || !(entity instanceof LocalPlayer player)) return;
        if (!context.firstPerson()) {
            if (!HoldMyItemsCompat.LOADED) return;
            if (context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) context = ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
            else if (context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) context = ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
            else return;
        }
        var hands = RendererManager.getHandRenderer();
        if (hands != null && hands.submitHeldItem(player, stack, context, poses, collector, light)) ci.cancel();
    }
}
