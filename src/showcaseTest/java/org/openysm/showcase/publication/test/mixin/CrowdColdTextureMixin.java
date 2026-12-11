package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.openysm.showcase.client.texture.OuterFileTexture;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = OuterFileTexture.class, remap = false)
abstract class CrowdColdTextureMixin {
    @Unique private long showcase$coldTextureStarted;

    // Start before decode, after the existing-texture return. The last return follows upload and image close.
    @Inject(method = "doLoad()V", at = @At(value = "NEW", target = "([B)Ljava/io/ByteArrayInputStream;"))
    private void showcase$beginColdTexture(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        showcase$coldTextureStarted = CrowdBenchProbe.isCapturing() ? System.nanoTime() : 0L;
    }

    @Inject(method = "doLoad()V", at = @At("TAIL"))
    private void showcase$endColdTexture(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        long started = showcase$coldTextureStarted;
        showcase$coldTextureStarted = 0L;
        if (started != 0L && CrowdBenchProbe.isCapturing()) CrowdBenchProbe.coldStage(0, System.nanoTime() - started);
    }
}
