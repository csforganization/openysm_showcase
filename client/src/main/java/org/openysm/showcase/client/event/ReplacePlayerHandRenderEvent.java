package org.openysm.showcase.client.event;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.util.CameraUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

public class ReplacePlayerHandRenderEvent {

    private ReplacePlayerHandRenderEvent() {}

    static @Nullable PlayerCapability activeCapability(Player player) {
        var client = Minecraft.getInstance();
        if (!OpenYsmShowcase.isAvailable() || !(player instanceof LocalPlayer localPlayer)
                || localPlayer != client.player || !CameraUtil.isLocalFirstPerson(client)
                || ShowcaseClient.isLocalVanilla() || GeneralConfig.DISABLE_SELF_MODEL.get() || GeneralConfig.DISABLE_SELF_HANDS.get()) {
            return null;
        }
        return PlayerCapability.get(localPlayer).filter(cap -> cap.isModelActive() && cap.getModelAssembly() != null).orElse(null);
    }

    public static boolean onRenderArm(Player player, HumanoidArm arm, PoseStack poses, SubmitNodeCollector collector, int light) {
        var cap = activeCapability(player);
        if (cap == null) return false;
        var hands = RendererManager.getHandRenderer();
        if (hands == null) return false;
        hands.submitArmEffect((LocalPlayer) player, arm, poses, collector, light);
        var mesh = cap.getModelAssembly().getAnimationBundle().getArmModel();
        if (!(arm == HumanoidArm.LEFT ? mesh.hasCustomLeftHand : mesh.hasCustomRightHand)) return false;
        return hands.renderHandItem((LocalPlayer) player, cap, arm, poses, collector, light,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
    }
}
