package org.openysm.showcase.fabric.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.openysm.showcase.client.event.RenderFirstPlayerBackground;
import org.openysm.showcase.client.renderer.RendererManager;
import org.spongepowered.asm.mixin.Mixin;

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
}
