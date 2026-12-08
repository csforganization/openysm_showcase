package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MaidModelScreen.class, remap = false)
abstract class MaidPickerObservationMixin {
    @Shadow @Final private PlayerPreviewEntity currentPreview;

    @Inject(method = "centered", at = @At("HEAD"))
    private void observeName(GuiGraphicsExtractor graphics, Component message, int x, int y,
                             int maxWidth, CallbackInfo callback) {
        if (message.getContents() instanceof TranslatableContents text
                && text.getKey().equals("gui.openysm_showcase.showcase.maid.current")) {
            MaidFixtureClient.observePickerName((MaidModelScreen) (Object) this, message.getString());
        }
    }

    @Inject(method = "renderModelPreview", at = @At("RETURN"))
    private void observePreview(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                float partialTick, CallbackInfo callback) {
        MaidFixtureClient.observePickerPreview((MaidModelScreen) (Object) this,
                currentPreview.isModelReady() ? currentPreview.getModelId() : "");
    }
}
