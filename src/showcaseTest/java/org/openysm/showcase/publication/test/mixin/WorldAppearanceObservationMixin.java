package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.geo.IGeoRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(IGeoRenderer.class)
interface WorldAppearanceObservationMixin {
    @Inject(method = "renderWithBoneAndRenderType", at = @At("RETURN"))
    private void captureBody(AnimatedGeoModel model, AnimatableEntity<?> entity, float partialTick, RenderType material,
                             Identifier texture, PoseStack pose, SubmitNodeCollector collector, int textureIndex,
                             VertexConsumer consumer, int light, int overlay, float red, float green, float blue,
                             float alpha, CallbackInfo callback) {
        if (entity instanceof PlayerCapability player && !ModelPreviewRenderer.isPreview() && !material.isOutline()
                && collector != null && !model.getGeoModel().bakedBones().isEmpty()
                && model.getMatrixData().length >= model.getGeoModel().bakedBones().size() * 12L) {
            String action = player.isModelSwitching() ? player.getSelectedModelId() : "";
            WireTap.observeWorldBody(player.getEntity(), player.getModelId(), player.getCurrentTextureName(), action,
                    player.isModelReady() && texture.equals(player.getTextureLocation()));
        }
    }
}
