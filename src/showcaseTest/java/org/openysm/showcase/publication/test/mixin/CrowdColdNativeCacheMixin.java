package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GeoModel.class, remap = false)
abstract class CrowdColdNativeCacheMixin {
    @Unique private long showcase$coldNativeStarted;

    // This measures render-thread packing/JNI after the guards and lock acquisition, not any
    // wait to enter the synchronized renderNative/buildNativeCache methods or work done on a worker.
    @Inject(method = "buildNativeCache()V", at = @At(value = "INVOKE",
            target = "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;packedNativeCacheBytes()J"))
    private void showcase$beginColdNative(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        showcase$coldNativeStarted = CrowdBenchProbe.isCapturing() ? System.nanoTime() : 0L;
    }

    // Only the packing path reaches TAIL; the oversize rejection returns earlier.
    @Inject(method = "buildNativeCache()V", at = @At("TAIL"))
    private void showcase$endColdNative(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        long started = showcase$coldNativeStarted;
        showcase$coldNativeStarted = 0L;
        if (started != 0L && CrowdBenchProbe.isCapturing()) CrowdBenchProbe.coldStage(1, System.nanoTime() - started);
    }
}
