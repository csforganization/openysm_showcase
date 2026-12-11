package org.openysm.showcase.client.event;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.util.CameraUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.internal.compat.firstperson.FirstPersonCompat;
import org.openysm.showcase.internal.compat.playeranimator.PlayerAnimatorCompat;
import org.openysm.showcase.internal.compat.realcamera.RealCameraCompat;

public class ReplacePlayerRenderEvent {

    private ReplacePlayerRenderEvent() {
    }

    public static boolean onRenderPlayerPre(Player entity, AvatarRenderState renderState, float partialTick, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        if (!OpenYsmShowcase.isAvailable()) {
            return false;
        }
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (entity.equals(localPlayer) && GeneralConfig.DISABLE_SELF_MODEL.get().booleanValue()) {
            return false;
        }
        if ((!entity.equals(localPlayer) && GeneralConfig.DISABLE_OTHER_MODEL.get().booleanValue()) || CameraUtil.isBodySpectator(entity)) {
            return false;
        }
        if (entity == localPlayer && ShowcaseClient.isLocalVanilla()) return false;
        if (!ModelPreviewRenderer.isPreview()) {
            if (renderState.isInvisible && renderState.isInvisibleToPlayer && !renderState.appearsGlowing()) return false;
            if (!ShowcaseModels.prepareWorldAppearance(entity)) return false;
        }
        boolean[] cancelled = {false};
        PlayerCapability.get(entity).ifPresent(cap -> {
            if (cap.isModelActive()) {
                if (!CameraUtil.isFirstPerson(cap)
                        || FirstPersonCompat.isFirstPersonActive()
                        || RealCameraCompat.isActive()
                        || GeneralConfig.DISABLE_EXTERNAL_FP_ANIM.get().booleanValue()
                        || !PlayerAnimatorCompat.isPlayerAnimated(localPlayer)) {
                    cancelled[0] = true;
                    RenderContext.enter(collector, cameraState);
                    try {
                        int packedLight = ModelPreviewRenderer.isPreview()
                                ? net.minecraft.util.LightCoordsUtil.FULL_BRIGHT
                                : renderState.lightCoords;
                        RendererManager.getPlayerRenderer().render(entity, renderState, entity.getYRot(), ModelPreviewRenderer.isPreview() ? 1.0f : partialTick, poseStack, collector, packedLight);
                    } finally {
                        RenderContext.exit();
                    }
                }
            }
        });
        return cancelled[0];
    }
}
