package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientModelManager.class, remap = false)
abstract class CrowdColdDirectoryInstallMixin {
    @Unique private static final String INSTALL = "installDirectoryAssembly(Lorg/openysm/showcase/client/DeferredDirectoryCatalog;"
            + "Ljava/lang/String;Lorg/openysm/showcase/client/model/ModelAssembly;)V";
    @Unique private static long showcase$coldDirectoryStarted;

    // Start at map allocation after the stale-catalog/local-only guard, then include widget notification.
    @Inject(method = INSTALL, at = @At(value = "NEW",
            target = "(Ljava/util/Map;)Lit/unimi/dsi/fastutil/objects/Object2ReferenceOpenHashMap;"))
    private static void showcase$beginColdDirectory(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        showcase$coldDirectoryStarted = CrowdBenchProbe.isCapturing() ? System.nanoTime() : 0L;
    }

    @Inject(method = INSTALL, at = @At("TAIL"))
    private static void showcase$endColdDirectory(CallbackInfo ignored) {
        if (!RenderSystem.isOnRenderThread()) return;
        long started = showcase$coldDirectoryStarted;
        showcase$coldDirectoryStarted = 0L;
        if (started != 0L && CrowdBenchProbe.isCapturing()) CrowdBenchProbe.coldStage(2, System.nanoTime() - started);
    }
}
