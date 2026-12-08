package org.openysm.showcase.client.event;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.CustomEntityTranslucentRenderType;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

public class RenderFirstPlayerBackground {
    // 因为RenderHandEvent可有几率会渲染多次，所以为了避免多次渲染，这样设计
    private static boolean currentFrameRendered = false;

    private RenderFirstPlayerBackground() {
    }

    public static void resetFrame() {
        currentFrameRendered = false;
    }

    public static void onRenderHand(PoseStack poseStack, SubmitNodeCollector multiBufferSource, int packedLight, float partialTick) {
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        if (ShowcaseClient.isLocalVanilla() || GeneralConfig.DISABLE_SELF_MODEL.get()) {
            return;
        }
        if (GeneralConfig.DISABLE_SELF_HANDS.get()) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || currentFrameRendered) {
            return;
        }
        currentFrameRendered = true;
        PlayerCapability.get(player).ifPresent(cap -> {
            if (!cap.isModelActive()) {
                return;
            }
            String modelId = cap.getModelId();
            ModelAssembly modelAssembly = cap.getModelAssembly();
            if (modelAssembly == null || !modelAssembly.getAnimationBundle().getArmModel().hasCustomLimbs) {
                return;
            }
            var event = new SpecialPlayerRenderEvent(player, cap, modelId);
            if (SpecialPlayerRenderEvent.post(event).isFalse()) return;
            var model = RendererManager.getHandRenderer().prepareHandPose(player, cap, partialTick);
            if (model == null) return;
            Identifier override = event.getTextureLocation();
            Identifier texture = override == null ? cap.getTextureLocation() : override;
            poseStack.pushPose();
            try {
                if (Minecraft.getInstance().options.bobView().get()) {
                    applyHandTransform(poseStack, partialTick, player);
                }
                poseStack.translate(0.0d, -1.5d, 0.0d);
                NativeModelRenderer.submitMesh(multiBufferSource, poseStack, CustomEntityTranslucentRenderType.get(texture), texture,
                        model.getGeoModel(), model.getMatrixData(), null, 3, packedLight, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
            } finally {
                poseStack.popPose();
            }
        });
    }

    private static void applyHandTransform(PoseStack poseStack, float partialTick, Player player) {
        AbstractClientPlayer ap = (AbstractClientPlayer) player;
        float walkPhase = ap.avatarState().getBackwardsInterpolatedWalkDistance(partialTick);
        float fLerp = ap.avatarState().getInterpolatedBob(partialTick);
        poseStack.translate((-Mth.sin(walkPhase * 3.1415927f)) * fLerp * 0.5f, Math.abs(Mth.cos(walkPhase * 3.1415927f) * fLerp), 0.0d);
        poseStack.mulPose(Axis.ZN.rotationDegrees(Mth.sin(walkPhase * 3.1415927f) * fLerp * 3.0f));
        poseStack.mulPose(Axis.XN.rotationDegrees(Math.abs(Mth.cos((walkPhase * 3.1415927f) - 0.2f) * fLerp) * 5.0f));
    }
}
