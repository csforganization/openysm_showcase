package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShowcaseMaidRenderer.class, remap = false)
abstract class MaidShowcaseDrawMixin {
    @Unique private static float showcase$entityY;
    @Unique private static float showcase$footY;
    @Unique private static float showcase$hipY;
    @Unique private static float showcase$footLift;

    @Inject(method = "submit", at = @At("HEAD"))
    private static void showcase$start(Object renderer, LivingEntityRenderState state, PoseStack poses,
                                       SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                       CallbackInfoReturnable<Boolean> result) {
        showcase$entityY = poses.last().pose().m31();
        showcase$footY = Float.NaN;
        showcase$hipY = Float.NaN;
        showcase$footLift = Float.NaN;
    }

    @Inject(method = "submit", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lorg/openysm/showcase/geckolib3/geo/NativeModelRenderer;submitMesh("
                    + "Lnet/minecraft/client/renderer/SubmitNodeCollector;Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/resources/Identifier;"
                    + "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;[F[FIIIFFFF)V"))
    private static void showcase$contact(Object renderer, LivingEntityRenderState state, PoseStack poses,
                                         SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                         CallbackInfoReturnable<Boolean> result) {
        if (!(state instanceof EntityMaidRenderState nativeState)
                || !((Object) nativeState.maid instanceof MaidRenderAttachment attached)) return;
        var model = attached.openysm_showcase$getAnimatable();
        if (model == null || model.getCurrentModel() == null) return;
        var animated = model.getCurrentModel();
        var bones = animated.getGeoModel().bakedBones();
        for (int i = 0; i < bones.size(); i++) {
            var bone = bones.get(i);
            float lift = animated.getMatrixData()[i * 12 + 4];
            // Each authored probe cube translates independently from a fixed bind height.
            if (bone.name.equals("foot_probe")) {
                showcase$footLift = lift;
                showcase$footY = poses.last().pose().transformPosition(new org.joml.Vector3f(0, (bone.pivotY + lift) / 16, 0)).y - showcase$entityY;
            } else if (bone.name.equals("seat_group") || bone.name.equals("hips")) {
                showcase$hipY = poses.last().pose().transformPosition(new org.joml.Vector3f(0, (10 + lift) / 16, 0)).y - showcase$entityY;
            }
        }
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private static void showcase$observed(Object renderer, LivingEntityRenderState state, PoseStack poses,
                                          SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                          CallbackInfoReturnable<Boolean> result) {
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() == null && result.getReturnValueZ()
                && state instanceof EntityMaidRenderState nativeState
                && (Object) nativeState.maid instanceof MaidRenderAttachment attached) {
            MaidFixtureClient.observeOutline(nativeState.maid, state.outlineColor);
            var model = attached.openysm_showcase$getAnimatable();
            if (model == null || model.getCurrentModel() == null) return;
            var animated = model.getCurrentModel();
            var bones = animated.getGeoModel().bakedBones();
            int cubeCount = 0;
            var probes = new java.util.HashMap<String, Float>();
            float roll = Float.NaN;
            float syncPitch = Float.NaN;
            for (int i = 0; i < bones.size(); i++) {
                var bone = bones.get(i);
                cubeCount += bone.cubes.size();
                if (bone.name.endsWith("_probe")) probes.put(bone.name, animated.getMatrixData()[i * 12 + 3]);
                // The native submission consumes this same per-bone rotation (XYZ radians, stride 12).
                if (bone.name.equals("replay_probe")) {
                    syncPitch = animated.getMatrixData()[i * 12];
                    roll = animated.getMatrixData()[i * 12 + 2];
                }
            }
            var controller = model.getAnimationData().getAnimationControllerByName("maid.main");
            if (controller == null) controller = model.getAnimationData().getAnimationControllerByName("player.main");
            String clip = controller == null ? "missing main controller" : controller.getCurrentAnimation();
            MaidFixtureClient.observeProbes(nativeState.maid, probes, model.maidBegging());
            MaidFixtureClient.observe(nativeState.maid, model.getModelId() + ":" + model.getCurrentTextureName(),
                    cubeCount, model.getTextureLocation().toString(), roll, syncPitch, model.maidSitting(), state.walkAnimationSpeed,
                     showcase$footY, showcase$footLift, showcase$hipY, clip);
        }
    }
}
