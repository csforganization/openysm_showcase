package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.client.event.ReplacePlayerRenderEvent;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ReplacePlayerRenderEvent.class)
abstract class VanillaAppearanceObservationMixin {
    @Unique private static long openysm_showcase$beforeBody;

    @Inject(method = "onRenderPlayerPre", at = @At("HEAD"))
    private static void countBefore(Player player, AvatarRenderState state, float partialTick, PoseStack pose,
                                    SubmitNodeCollector collector, CameraRenderState camera,
                                    CallbackInfoReturnable<Boolean> callback) {
        if (WireTap.isPublisher(player.getUUID()) && !ModelPreviewRenderer.isPreview()) {
            openysm_showcase$beforeBody = WireTap.worldBodySubmissions();
        }
    }

    @Inject(method = "onRenderPlayerPre", at = @At("RETURN"))
    private static void observeFallback(Player player, AvatarRenderState state, float partialTick, PoseStack pose,
                                        SubmitNodeCollector collector, CameraRenderState camera,
                                        CallbackInfoReturnable<Boolean> callback) {
        if (!WireTap.isPublisher(player.getUUID()) || ModelPreviewRenderer.isPreview() || state.isInvisibleToPlayer) return;
        if (!callback.getReturnValue()) {
            WireTap.observeWorldBody(player, "vanilla", "", "", false);
        } else if (WireTap.worldBodySubmissions() == openysm_showcase$beforeBody) {
            WireTap.observeWorldBody(player, "missing", "", "", false);
        }
    }
}
