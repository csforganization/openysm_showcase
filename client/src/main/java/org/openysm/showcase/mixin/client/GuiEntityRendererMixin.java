package org.openysm.showcase.mixin.client;

import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.client.renderer.PreviewEntityRegistry;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.client.renderer.RendererManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.gui.pip.GuiEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(GuiEntityRenderer.class)
public class GuiEntityRendererMixin {
    @WrapMethod(method = "renderToTexture(Lnet/minecraft/client/renderer/state/gui/pip/GuiEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V")
    private void openysm_showcase$withPreviewMode(GuiEntityRenderState state, PoseStack poses, SubmitNodeCollector collector,
                                     Operation<Void> original) {
        boolean previousPreview = ModelPreviewRenderer.isPreview();
        boolean previousOverlay = ModelPreviewRenderer.isExtraPlayer();
        ModelPreviewRenderer.setPreviewMode(true);
        ModelPreviewRenderer.setExtraPlayerMode(ModelPreviewRenderer.isOverlayState(state.renderState()));
        try {
            original.call(state, poses, collector);
        } finally {
            ModelPreviewRenderer.setPreviewMode(previousPreview);
            ModelPreviewRenderer.setExtraPlayerMode(previousOverlay);
            PreviewEntityRegistry.remove(state.renderState());
        }
    }

    @Redirect(method = "renderToTexture(Lnet/minecraft/client/renderer/state/gui/pip/GuiEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private void openysm_showcase$submitPreview(EntityRenderDispatcher dispatcher, EntityRenderState state,
                                    CameraRenderState camera, double x, double y, double z,
                                    PoseStack poses, SubmitNodeCollector collector) {
        PreviewEntityRegistry.Entry entry = PreviewEntityRegistry.getEntry(state);
        if (entry == null || entry.animatable() == null || !(state instanceof AvatarRenderState avatar)) {
            dispatcher.submit(state, camera, x, y, z, poses, collector);
            return;
        }
        RenderContext.enter(collector, camera);
        try {
            if (entry.beforeEntity() != null) entry.beforeEntity().render(poses, collector, state.lightCoords);
            float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
            RendererManager.getPlayerRenderer().renderEntity(entry.animatable(), avatar, 0.0f, partial, poses, collector, state.lightCoords);
            if (entry.afterEntity() != null) entry.afterEntity().render(poses, collector, state.lightCoords);
        } finally {
            RenderContext.exit();
        }
    }
}
