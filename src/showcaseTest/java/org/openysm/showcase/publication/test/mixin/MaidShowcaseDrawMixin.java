package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidFrame;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.client.ShowcaseMaidClient.RenderLook;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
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

    @Inject(method = "submitBody", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lorg/openysm/showcase/geckolib3/geo/NativeModelRenderer;submitMesh("
                    + "Lnet/minecraft/client/renderer/SubmitNodeCollector;Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/resources/Identifier;"
                    + "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;[F[FIIIFFFF)V"))
    private static void showcase$contact(ShowcaseMaidAnimatable subject, RenderLook look, LivingEntityRenderState state, PoseStack poses,
                                          SubmitNodeCollector collector, ShowcaseMaidRenderer.RotationSetup rotations,
                                          float partialTick, @Coerce Object access, Object renderer,
                                          CallbackInfoReturnable<Boolean> result) {
        if (!(state instanceof EntityMaidRenderState nativeState)
                || !((Object) MaidFrame.entity(nativeState) instanceof MaidRenderAttachment attached)) return;
        var model = attached.openysm_showcase$getAnimatable();
        if (model == null || model.getCurrentModel() == null) return;
        var animated = model.getCurrentModel();
        var mesh = animated.getGeoModel();
        var bones = mesh.bakedBones();
        // Inspect the pose actually sent to NativeModelRenderer, including the world support correction.
        var transforms = new org.joml.Matrix4f[bones.size()];
        var visible = new boolean[bones.size()];
        float[] data = animated.getMatrixData();
        float minimum = Float.POSITIVE_INFINITY, maximum = Float.NEGATIVE_INFINITY, headY = Float.NaN;
        int finite = 0, invalid = 0;
        for (int step = 0; step < bones.size(); step++) {
            int index = mesh.boneAtEvaluationStep(step);
            var bone = bones.get(index);
            int parent = bone.parentIdx, p = index * 12;
            transforms[index] = new org.joml.Matrix4f(parent < 0 ? poses.last().pose() : transforms[parent])
                    .translate((bone.pivotX - data[p + 3]) / 16, (bone.pivotY + data[p + 4]) / 16, (bone.pivotZ + data[p + 5]) / 16)
                    .rotateZYX(data[p + 2], data[p + 1], data[p])
                    .scale(data[p + 6], data[p + 7], data[p + 8]);
            var matrix = transforms[index];
            visible[index] = (parent < 0 || visible[parent] && data[parent * 12 + 10] == 0)
                    && data[p + 6] != 0 && data[p + 7] != 0 && data[p + 8] != 0;
            if (bone.name.equalsIgnoreCase("head")) headY = matrix.m31() - showcase$entityY;
            matrix.translate(-bone.pivotX / 16, -bone.pivotY / 16, -bone.pivotZ / 16);
            if (!visible[index]) continue;
            for (var cube : bone.cubes) for (var quad : cube.quads) {
                for (int v = 0; v < quad.positions.length; v += 3) {
                    float y = matrix.m01() * quad.positions[v] + matrix.m11() * quad.positions[v + 1]
                            + matrix.m21() * quad.positions[v + 2] + matrix.m31() - showcase$entityY;
                    if (Float.isFinite(y)) {
                        minimum = Math.min(minimum, y);
                        maximum = Math.max(maximum, y);
                        finite++;
                    } else invalid++;
                }
            }
        }
        MaidFixtureClient.observeBodyGeometry((EntityMaid) MaidFrame.entity(nativeState), poses.last().pose().m31() - showcase$entityY,
                headY, finite, invalid, minimum, maximum);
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
                && (Object) MaidFrame.entity(nativeState) instanceof MaidRenderAttachment attached) {
            MaidFixtureClient.observeOutline((EntityMaid) MaidFrame.entity(nativeState), state.outlineColor);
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
            MaidFixtureClient.observeProbes((EntityMaid) MaidFrame.entity(nativeState), probes, model.maidBegging());
            MaidFixtureClient.observe((EntityMaid) MaidFrame.entity(nativeState), model.getModelId() + ":" + model.getCurrentTextureName(),
                    cubeCount, model.getTextureLocation().toString(), roll, syncPitch, model.maidSitting(), state.walkAnimationSpeed,
                     showcase$footY, showcase$footLift, showcase$hipY, clip);
        }
    }
}
