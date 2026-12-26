package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.openysm.showcase.publication.test.FirstPersonProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ItemInHandRenderer.class, priority = 900)
abstract class FirstPersonVanillaProbe {
    @Inject(method = "submitHandsWithItems", at = @At("HEAD"))
    private void frame(float partialTick, PoseStack poses, SubmitNodeCollector collector,
                       LocalPlayer player, int light, CallbackInfo ci) {
        FirstPersonProbe.beginHands();
    }

    @Inject(method = "submitHandsWithItems", at = @At("RETURN"))
    private void endFrame(float partialTick, PoseStack poses, SubmitNodeCollector collector,
                          LocalPlayer player, int light, CallbackInfo ci) {
        FirstPersonProbe.endHands();
    }

    @Inject(method = "renderMap", at = @At("HEAD"))
    private void drawMap(PoseStack poses, SubmitNodeCollector collector, int light, ItemStack stack, CallbackInfo ci) {
        FirstPersonProbe.draw("map");
    }

    @Inject(method = "renderItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private void vanillaItem(LivingEntity entity, ItemStack stack, ItemDisplayContext ctx, PoseStack poses,
                             SubmitNodeCollector collector, int light, CallbackInfo ci) {
        FirstPersonProbe.item("vanilla", ctx, stack);
    }
}
