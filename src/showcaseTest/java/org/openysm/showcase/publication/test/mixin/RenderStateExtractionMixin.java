package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.client.renderer.EntityRenderStateBindings;
import org.openysm.showcase.client.renderer.RenderContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A second extraction overwrites third-party state already mounted for this submission. */
@Mixin(EntityRenderer.class)
abstract class RenderStateExtractionMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void showcase$checkExtraction(Entity entity, EntityRenderState state, float partialTick, CallbackInfo ci) {
        // Fresh states, including those created for nested previews, are bound only after extraction.
        if (RenderContext.collector() != null && EntityRenderStateBindings.get(state) != null) {
            throw new AssertionError("Showcase re-extracted a bound state during submission for " + entity.getType());
        }
    }
}
