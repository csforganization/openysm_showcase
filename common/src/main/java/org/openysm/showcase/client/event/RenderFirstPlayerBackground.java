package org.openysm.showcase.client.event;

import org.openysm.showcase.client.renderer.FirstPersonBody;
import org.openysm.showcase.client.renderer.RendererManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.util.Mth;

public class RenderFirstPlayerBackground {
    private RenderFirstPlayerBackground() {}

    public static void onRenderHand(PoseStack poses, SubmitNodeCollector collector, int light, float partialTick) {
        var client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null) return;
        var cap = ReplacePlayerHandRenderEvent.activeCapability(player);
        if (cap == null) return;
        var armMesh = cap.getModelAssembly().getAnimationBundle().getArmModel();
        // Single-mesh imports already draw this branch as part of their world avatar.
        if (!armMesh.hasCustomLimbs || FirstPersonBody.drewMesh(player, armMesh)) return;
        var pose = RendererManager.getHandRenderer().prepareHandPose(player, cap, partialTick);
        if (pose == null) return;
        poses.pushPose();
        try {
            if (client.options.bobView().get()) applyHandTransform(poses, partialTick, player);
            poses.translate(0.0d, -1.5d, 0.0d);
            pose.submit(poses, collector, light, 3);
        } finally {
            poses.popPose();
        }
    }

    private static void applyHandTransform(PoseStack poses, float partialTick, LocalPlayer player) {
        float walkPhase = player.avatarState().getBackwardsInterpolatedWalkDistance(partialTick);
        float bob = player.avatarState().getInterpolatedBob(partialTick);
        poses.translate(-Mth.sin(walkPhase * 3.1415927f) * bob * 0.5f, Math.abs(Mth.cos(walkPhase * 3.1415927f) * bob), 0.0d);
        poses.mulPose(Axis.ZN.rotationDegrees(Mth.sin(walkPhase * 3.1415927f) * bob * 3.0f));
        poses.mulPose(Axis.XN.rotationDegrees(Math.abs(Mth.cos(walkPhase * 3.1415927f - 0.2f) * bob) * 5.0f));
    }
}
