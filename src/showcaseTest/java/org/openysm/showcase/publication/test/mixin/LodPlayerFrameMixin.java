package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.openysm.showcase.publication.test.LodPlayerProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class LodPlayerFrameMixin {
    @Inject(method = "renderLevel(Lnet/minecraft/client/DeltaTracker;)V", at = @At("HEAD"))
    private void showcase$lodPlayerBegin(CallbackInfo ignored) {
        LodPlayerProbe.beginFrame();
    }

    // The picker renders to its own GUI collector after renderLevel has returned.
    @Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
    private void showcase$lodPlayerEnd(CallbackInfo ignored) {
        LodPlayerProbe.endFrame();
    }
}
