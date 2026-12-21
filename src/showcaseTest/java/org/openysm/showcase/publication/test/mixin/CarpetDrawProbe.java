package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.test.CarpetProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShowcaseMaidRenderer.class, remap = false)
abstract class CarpetDrawProbe {
    @Inject(method = "submitBot", at = @At("RETURN"))
    private static void showcase$observe(RemotePlayer bot, AvatarRenderState state, PoseStack poses,
                                         SubmitNodeCollector collector, CameraRenderState camera,
                                         ShowcaseMaidRenderer.RotationSetup rotations, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) CarpetProbe.drawn(bot, state.outlineColor);
        else if (!state.isInvisible && !state.isInvisibleToPlayer && !state.isSpectator) CarpetProbe.nativeFrame(bot);
    }
}
