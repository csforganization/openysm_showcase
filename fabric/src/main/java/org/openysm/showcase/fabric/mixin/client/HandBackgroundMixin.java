package org.openysm.showcase.fabric.mixin.client;

import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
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
}
