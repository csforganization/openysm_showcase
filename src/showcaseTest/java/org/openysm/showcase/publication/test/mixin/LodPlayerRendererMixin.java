package org.openysm.showcase.publication.test.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.geo.GeoReplacedEntityRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.LodPlayerProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GeoReplacedEntityRenderer.class, remap = false)
abstract class LodPlayerRendererMixin {
    @WrapOperation(method = "renderEntityWithTexture", at = @At(value = "INVOKE",
            target = "Lorg/openysm/showcase/geckolib3/geo/GeoReplacedEntityRenderer;renderBodyMesh("
                    + "Lorg/openysm/showcase/geckolib3/geo/animated/AnimatedGeoModel;"
                    + "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;"
                    + "Lorg/openysm/showcase/geckolib3/core/AnimatableEntity;"
                    + "Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/resources/Identifier;"
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;IIFFFF)V"))
    private void showcase$lodPlayerBody(GeoReplacedEntityRenderer<?, ?, ?> renderer, AnimatedGeoModel model, GeoModel mesh,
                                        AnimatableEntity<?> animatable, RenderType material, Identifier texture,
                                        PoseStack poses, SubmitNodeCollector collector, int light, int overlay,
                                        float red, float green, float blue, float alpha, Operation<Void> original,
                                        @Local(argsOnly = true) AvatarRenderState state, @Local AnimationEvent<?> event) {
        boolean tracking = !material.isOutline() && LodPlayerProbe.beginBody(animatable, model, mesh, texture, state, event);
        try {
            original.call(renderer, model, mesh, animatable, material, texture, poses, collector, light, overlay,
                    red, green, blue, alpha);
        } finally {
            if (tracking) LodPlayerProbe.endBody();
        }
    }
}
