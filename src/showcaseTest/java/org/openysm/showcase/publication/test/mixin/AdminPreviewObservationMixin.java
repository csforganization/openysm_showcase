package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPreviewRenderer.class)
abstract class AdminPreviewObservationMixin {
    @Inject(method = "submitAdminPreview", at = @At("RETURN"))
    private static void observePreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                       PlayerPreviewEntity avatar, boolean model, float zoom, float yaw, float pitch,
                                       float partialTick, CallbackInfo callback) {
        if (right > left && bottom > top && (!model || avatar.isModelReady())) {
            WireTap.observePreview(model, model ? avatar.getCurrentTextureName() : "", avatar.getEntity().getUUID(), yaw);
        }
    }
}
