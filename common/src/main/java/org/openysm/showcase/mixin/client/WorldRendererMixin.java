package org.openysm.showcase.mixin.client;

import org.openysm.showcase.client.entity.EntityRenderCache;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LevelRenderer.class)
public class WorldRendererMixin {
    @WrapMethod(method = "submitEntities")
    private void openysm_showcase$withWorldPreparation(PoseStack poses, LevelRenderState state, SubmitNodeCollector collector,
                                          Operation<Void> original) {
        ModelPreviewRenderer.setFirstPersonMode(true);
        try {
            EntityRenderCache.tick(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true));
            original.call(poses, state, collector);
        } finally {
            EntityRenderCache.clear();
            ModelPreviewRenderer.setFirstPersonMode(false);
        }
    }
}
