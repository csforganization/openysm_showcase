package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.entity.PlayerGeoEntity;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.geo.LayerTypeConstants;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import com.mojang.blaze3d.vertex.PoseStack;
import org.jetbrains.annotations.Nullable;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;

public class HandItemRenderer {

    private PlayerGeoEntity geoModel;
    private boolean handPass;
    private boolean posePrepared;
    private PreparedPose handPose;
    private int animatedArms;

    public void beginHandPass() {
        handPass = true;
    }

    public void endHandPass() {
        handPass = false;
        posePrepared = false;
        handPose = null;
    }

    public @Nullable PreparedPose prepareHandPose(LocalPlayer player, PlayerCapability capability, float partialTick) {
        if (handPass && posePrepared) return handPose;
        var result = evaluateHandPose(player, capability, partialTick);
        if (handPass) {
            handPose = result;
            posePrepared = true;
        }
        return result;
    }

    private @Nullable PreparedPose evaluateHandPose(LocalPlayer player, PlayerCapability capability, float partialTick) {
        if (this.geoModel == null || this.geoModel.getEntity() != player || this.geoModel.getPlayerCapability() != capability) {
            this.geoModel = new PlayerGeoEntity(player, capability);
        }
        this.geoModel.tickModel();
        var model = this.geoModel.getCurrentModel();
        if (model == null || this.geoModel.getModelAssembly() != capability.getModelAssembly()) return null;
        var event = new SpecialPlayerRenderEvent(player, capability, capability.getModelId());
        if (SpecialPlayerRenderEvent.post(event).isFalse() || this.geoModel.processAnimationImpl(partialTick, true) == null) return null;
        var bundle = capability.getModelAssembly().getAnimationBundle();
        animatedArms = 0;
        if (bundle.getArmModel() != bundle.getMainModel()) {
            for (IAnimationController<?> controller : this.geoModel.getAnimationData().getAnimationControllers()) {
                controller.forEachTransform(transform -> animatedArms |= bundle.getDedicatedArmParts(transform.getBoneTarget().bone.getBoneId()));
            }
        }
        Identifier texture = event.getTextureLocation() == null ? capability.getTextureLocation() : event.getTextureLocation();
        return new PreparedPose(model, texture, CustomEntityTranslucentRenderType.get(texture), animatedArms);
    }

    public boolean renderHandItem(LocalPlayer player, PlayerCapability capability, HumanoidArm arm, PoseStack poses,
                                  SubmitNodeCollector collector, int light, float partialTick) {
        var pose = prepareHandPose(player, capability, partialTick);
        if (pose == null) return false;
        poses.pushPose();
        try {
            poses.translate(arm == HumanoidArm.LEFT ? 0.25d : -0.25d, 1.8d, 0.0d);
            poses.scale(-1.0f, -1.0f, 1.0f);
            pose.submit(poses, collector, light, part(arm));
        } finally {
            poses.popPose();
        }
        return true;
    }

    private static int part(HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? LayerTypeConstants.TYPE_LEFT : LayerTypeConstants.TYPE_RIGHT;
    }

    public record PreparedPose(AnimatedGeoModel model, Identifier texture, RenderType material, int animatedArms) {
        public boolean animates(HumanoidArm arm) {
            return (animatedArms & part(arm)) != 0;
        }

        public void submit(PoseStack poses, SubmitNodeCollector collector, int light, int part) {
            NativeModelRenderer.submitMesh(collector, poses, material, texture, model.getGeoModel(), model.getMatrixData(),
                    model.getAbsPivotData(), part, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        }
    }
}
