package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class CrowdBenchFrameMixin {
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"))
    private void showcase$crowdBenchBegin(CallbackInfo ignored) {
        CrowdBenchProbe.beginFrame();
    }

    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
    private void showcase$crowdBenchEnd(CallbackInfo ignored) {
        CrowdBenchProbe.endFrame();
    }
}
