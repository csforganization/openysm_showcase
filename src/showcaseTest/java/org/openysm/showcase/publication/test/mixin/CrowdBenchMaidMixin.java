package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShowcaseMaidRenderer.class, remap = false)
abstract class CrowdBenchMaidMixin {
    @Unique private static final String SUBMIT = "submit(Ljava/lang/Object;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
            + "Lorg/openysm/showcase/internal/compat/touhoulittlemaid/fabric/client/ShowcaseMaidRenderer$RotationSetup;)Z";
    @Unique private static float showcase$unadjustedY;

    @Inject(method = SUBMIT, at = @At("HEAD"))
    private static void showcase$crowdBenchRoot(Object renderer, LivingEntityRenderState state, PoseStack poses,
                                                SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                                CallbackInfoReturnable<Boolean> ignored) {
        showcase$unadjustedY = poses.last().pose().m31();
    }

    // Observe the actual body mesh, not the optional outline submission. A typed redirect avoids varargs/boxing.
    @Redirect(method = SUBMIT, at = @At(value = "INVOKE", ordinal = 0,
                    target = "Lorg/openysm/showcase/geckolib3/geo/NativeModelRenderer;submitMesh("
                            + "Lnet/minecraft/client/renderer/SubmitNodeCollector;Lcom/mojang/blaze3d/vertex/PoseStack;"
                            + "Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/resources/Identifier;"
                            + "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;[F[FIIIFFFF)V"))
    private static void showcase$crowdBenchBody(SubmitNodeCollector collector, PoseStack poses, RenderType layer,
                                               Identifier texture, GeoModel mesh, float[] animation, float[] locators,
                                               int mask, int light, int overlay, float red, float green, float blue, float alpha,
                                               Object renderer, LivingEntityRenderState state, PoseStack renderPoses,
                                               SubmitNodeCollector renderCollector, ShowcaseMaidRenderer.RotationSetup rotations) {
        NativeModelRenderer.submitMesh(collector, poses, layer, texture, mesh, animation, locators,
                mask, light, overlay, red, green, blue, alpha);
        if (CrowdBenchProbe.isMeasuring() && state instanceof EntityMaidRenderState maidState
                && (Object) maidState.maid instanceof MaidRenderAttachment attachment) {
            var animated = attachment.openysm_showcase$getAnimatable().getCurrentModel();
            CrowdBenchProbe.submittedBody(maidState.maid.getId(), state.distanceToCameraSq, animated.getGeoModel(), mesh,
                    animation, poses.last().pose().m31() - showcase$unadjustedY);
        }
    }
}
