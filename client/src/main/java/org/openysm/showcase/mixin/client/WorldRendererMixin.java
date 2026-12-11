package org.openysm.showcase.mixin.client;

import org.openysm.showcase.client.entity.EntityRenderCache;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.firstperson.FirstPersonCompat;
import org.openysm.showcase.internal.compat.gun.swarfare.SWarfareCompat;
import org.openysm.showcase.internal.compat.realcamera.RealCameraCompat;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.client.renderer.CrowdRenderDetail;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(LevelRenderer.class)
public class WorldRendererMixin {
    @WrapMethod(method = "submitEntities")
    private void openysm_showcase$withWorldPreparation(PoseStack poses, LevelRenderState state, SubmitNodeCollector collector,
                                          Operation<Void> original) {
        var client = Minecraft.getInstance();
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        if (OpenYsmShowcase.isAvailable()) RendererManager.getHandRenderer().beginWorldFrame();
        ModelPreviewRenderer.setFirstPersonMode(true);
        try {
            CrowdRenderDetail.beginWorldFrame(client, state.cameraRenderState.isPanoramicMode);
            EntityRenderCache.tick(partialTick);
            original.call(poses, state, collector);
            openysm_showcase$submitOwnEffects(client, state, poses, collector, partialTick);
        } finally {
            CrowdRenderDetail.endWorldFrame();
            EntityRenderCache.clear();
            ModelPreviewRenderer.setFirstPersonMode(false);
        }
    }

    @Unique
    private static void openysm_showcase$submitOwnEffects(Minecraft client, LevelRenderState state, PoseStack poses,
                                                         SubmitNodeCollector collector, float partialTick) {
        var player = client.player;
        if (!OpenYsmShowcase.isAvailable() || !GeneralConfig.ENABLE_FIRST_PERSON_APPEARANCE.get()
                || player == null || client.getCameraEntity() != player
                || !client.options.getCameraType().isFirstPerson() || state.cameraRenderState.isPanoramicMode
                || player.isSpectator() || player.isInvisible() || player.isSleeping()
                || ShowcaseClient.isLocalVanilla() || GeneralConfig.DISABLE_SELF_MODEL.get()
                || FirstPersonCompat.isFirstPersonActive() || RealCameraCompat.isActive() || SWarfareCompat.isPlayerAiming(player)) return;
        for (var submitted : state.entityRenderStates) {
            if (submitted instanceof AvatarRenderState avatar && avatar.id == player.getId()) return;
        }
        if (!ShowcaseModels.prepareWorldAppearance(player)) return;
        var capability = PlayerCapability.get(player).orElse(null);
        if (capability != null && capability.isModelActive() && capability.isModelReady()) {
            RendererManager.getPlayerRenderer().submitFirstPersonAttackEffects(player, capability,
                    state.cameraRenderState, partialTick, poses, collector);
        }
    }
}
