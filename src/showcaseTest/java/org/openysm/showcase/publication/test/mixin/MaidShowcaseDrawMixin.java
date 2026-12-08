package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShowcaseMaidRenderer.class, remap = false)
abstract class MaidShowcaseDrawMixin {
    @Inject(method = "submit", at = @At("RETURN"))
    private static void showcase$observed(Object renderer, LivingEntityRenderState state, PoseStack poses,
                                          SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                          CallbackInfoReturnable<Boolean> result) {
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() == null && result.getReturnValueZ()
                && state instanceof EntityMaidRenderState nativeState
                && (Object) nativeState.maid instanceof MaidRenderAttachment attached) {
            var model = attached.openysm_showcase$getAnimatable();
            if (model == null || model.getCurrentModel() == null) return;
            var animated = model.getCurrentModel();
            var bones = animated.getGeoModel().bakedBones();
            int cubeCount = 0;
            float roll = Float.NaN;
            for (int i = 0; i < bones.size(); i++) {
                var bone = bones.get(i);
                cubeCount += bone.cubes.size();
                // The native submission consumes this same per-bone rotation (XYZ radians, stride 12).
                if (bone.name.equals("replay_probe")) roll = animated.getMatrixData()[i * 12 + 2];
            }
            MaidFixtureClient.observe(nativeState.maid, model.getModelId() + ":" + model.getCurrentTextureName(),
                    cubeCount, model.getTextureLocation().toString(), roll, nativeState.sitting, state.walkAnimationSpeed);
        }
    }
}
