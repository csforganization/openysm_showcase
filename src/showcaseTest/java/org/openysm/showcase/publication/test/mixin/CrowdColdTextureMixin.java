package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import org.openysm.showcase.client.texture.OuterFileTexture;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.ref.WeakReference;

@Mixin(value = OuterFileTexture.class, remap = false)
abstract class CrowdColdTextureMixin {
    @Unique private long showcase$syncStarted;
    @Unique private long showcase$decodedStarted;
    @Unique private long showcase$uploadStarted;
    @Unique private boolean showcase$uploaded;
    @Unique private volatile WeakReference<NativeImage> showcase$workerImage;

    @Inject(method = "decode()Lcom/mojang/blaze3d/platform/NativeImage;", at = @At("HEAD"), require = 0, expect = 0)
    private void showcase$failFirstWorkerDecode(CallbackInfoReturnable<NativeImage> ignored) {
        if (!RenderSystem.isOnRenderThread() && CrowdBenchProbe.failFirstWorkerDecode()) {
            throw new IllegalStateException("Fixture's one-time texture decode failure");
        }
    }

    // In either JAR, only a doLoad that reached a real upload counts; hot early returns do not.
    @Inject(method = "doLoad()V", at = @At("HEAD"))
    private void showcase$beginSync(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        showcase$syncStarted = CrowdBenchProbe.isCapturing() ? System.nanoTime() : 0L;
        showcase$uploaded = false;
    }

    @Inject(method = "doLoad()V", at = @At("RETURN"))
    private void showcase$endSync(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        long started = showcase$syncStarted;
        showcase$syncStarted = 0L;
        if (started != 0L && showcase$uploaded) CrowdBenchProbe.coldStage(CrowdBenchProbe.COLD_TEXTURE, System.nanoTime() - started);
    }

    // Candidate only: a standalone loadDecoded is the top-level render load; a synchronous doLoad already owns its timing.
    @Inject(method = "loadDecoded(Lcom/mojang/blaze3d/platform/NativeImage;)V", at = @At("HEAD"), require = 0, expect = 0)
    private void showcase$beginDecoded(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread() || showcase$syncStarted != 0L) return;
        showcase$decodedStarted = CrowdBenchProbe.isCapturing() ? System.nanoTime() : 0L;
        showcase$uploaded = false;
    }

    @Inject(method = "loadDecoded(Lcom/mojang/blaze3d/platform/NativeImage;)V", at = @At("RETURN"), require = 0, expect = 0)
    private void showcase$endDecoded(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread() || showcase$syncStarted != 0L) return;
        long started = showcase$decodedStarted;
        showcase$decodedStarted = 0L;
        if (started != 0L && showcase$uploaded) CrowdBenchProbe.coldStage(CrowdBenchProbe.COLD_TEXTURE, System.nanoTime() - started);
    }

    // A same-image identity match at upload proves worker decode without measuring any worker elapsed time.
    @Inject(method = "decode()Lcom/mojang/blaze3d/platform/NativeImage;", at = @At("RETURN"), require = 0, expect = 0)
    private void showcase$markWorkerDecode(CallbackInfoReturnable<NativeImage> result) {
        if (RenderSystem.isOnRenderThread()) return;
        NativeImage image = result.getReturnValue();
        if (image != null && CrowdBenchProbe.isLargeTexture(image.getWidth(), image.getHeight())) {
            showcase$workerImage = new WeakReference<>(image);
        }
    }

    @Inject(method = "upload(Lcom/mojang/blaze3d/platform/NativeImage;)V", at = @At("HEAD"))
    private void showcase$beginUpload(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        showcase$uploadStarted = showcase$syncStarted != 0L || showcase$decodedStarted != 0L ? System.nanoTime() : 0L;
    }

    @Inject(method = "upload(Lcom/mojang/blaze3d/platform/NativeImage;)V", at = @At("RETURN"))
    private void showcase$endUpload(NativeImage image, CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        long started = showcase$uploadStarted;
        showcase$uploadStarted = 0L;
        if (started == 0L) return;
        long elapsed = System.nanoTime() - started;
        boolean large = CrowdBenchProbe.isLargeTexture(image.getWidth(), image.getHeight());
        var workerImage = showcase$workerImage;
        boolean worker = large && workerImage != null && workerImage.get() == image;
        if (worker) showcase$workerImage = null;
        showcase$uploaded = true;
        CrowdBenchProbe.coldTextureUpload(elapsed, large, showcase$syncStarted != 0L, worker);
    }
}
