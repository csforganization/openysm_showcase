package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.geo.IGeoRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.FreeCameraProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(IGeoRenderer.class)
interface FreeCameraRenderProbe {
    @Inject(method = "renderBodyMesh", at = @At("RETURN"))
    private void observe(AnimatedGeoModel model, GeoModel mesh, AnimatableEntity<?> entity, RenderType material,
                         Identifier texture, PoseStack poses, SubmitNodeCollector collector,
                         int light, int overlay, float red, float green, float blue, float alpha, CallbackInfo ci) {
        if (entity instanceof PlayerCapability player && !material.isOutline() && !mesh.bakedBones().isEmpty()) {
            FreeCameraProbe.observeBody(player);
        }
    }
}
