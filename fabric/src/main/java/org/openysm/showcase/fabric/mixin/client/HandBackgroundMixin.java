package org.openysm.showcase.fabric.mixin.client;

import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
import org.openysm.showcase.client.event.ReplacePlayerHandRenderEvent;
import org.openysm.showcase.client.renderer.FirstPersonBody;
import org.openysm.showcase.client.renderer.RendererManager;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.vertex.PoseStack;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
public class HandBackgroundMixin {
    @Shadow
    private void renderPlayerArm(PoseStack poses, SubmitNodeCollector collector, int light, float equip, float swing, HumanoidArm arm) {
        throw new AssertionError();
    }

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

    @Inject(method = "submitArmWithItem", at = @At("HEAD"))
    private void openysm_showcase$submitDedicatedHeldArm(AbstractClientPlayer player, float partialTick, float pitch,
                                                        InteractionHand hand, float swing, ItemStack stack, float equip,
                                                        PoseStack poses, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        // Vanilla supplies its own arms for maps and the empty main hand.
        if (player instanceof LocalPlayer localPlayer && !stack.isEmpty() && !stack.has(DataComponents.MAP_ID)
                && !player.isInvisible() && !player.isScoping()) {
            HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
            if (ReplacePlayerHandRenderEvent.hasAnimatedHeldArm(localPlayer, arm, partialTick)) {
                poses.pushPose();
                try {
                    renderPlayerArm(poses, collector, light, equip, swing, arm);
                } finally {
                    poses.popPose();
                }
            }
        }
    }

    @WrapWithCondition(method = "submitArmWithItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"))
    private boolean openysm_showcase$submitOverlayItem(ItemInHandRenderer renderer, LivingEntity entity, ItemStack stack,
                                                       ItemDisplayContext context, PoseStack poses,
                                                       SubmitNodeCollector collector, int light) {
        if (!(entity instanceof AbstractClientPlayer player) || !context.firstPerson()) return true;
        var arm = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
        var hand = arm == player.getMainArm() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        return !FirstPersonBody.ownsItem(player, hand, stack);
    }
}
