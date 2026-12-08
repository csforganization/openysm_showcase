package org.openysm.showcase.mixin.client;

import org.openysm.showcase.client.entity.EntityRenderCache;
import org.openysm.showcase.client.renderer.FirstPersonBody;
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
        FirstPersonBody.beginFrame();
        ModelPreviewRenderer.setFirstPersonMode(true);
        try {
            EntityRenderCache.tick(partialTick);
            original.call(poses, state, collector);
            openysm_showcase$submitOwnBody(client, state, poses, collector, partialTick);
        } finally {
            EntityRenderCache.clear();
            ModelPreviewRenderer.setFirstPersonMode(false);
        }
    }

    @Unique
    private static void openysm_showcase$submitOwnBody(Minecraft client, LevelRenderState state, PoseStack poses,
                                                                SubmitNodeCollector collector, float partialTick) {
        var player = client.player;
        if (player == null || state.cameraRenderState.isPanoramicMode || !FirstPersonBody.canSubmit(player)) return;
        // Another renderer may already submit the camera player in the world pass.
        for (var submitted : state.entityRenderStates) {
            if (submitted instanceof AvatarRenderState avatar && avatar.id == player.getId()) return;
        }
        if (ShowcaseModels.prepareWorldAppearance(player)) {
            RendererManager.getPlayerRenderer().submitFirstPersonBody(player, state.cameraRenderState, partialTick, poses, collector);
        }
    }
}
