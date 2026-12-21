package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShowcaseMaidAnimatable.class, remap = false)
abstract class CrowdBenchAnimationTimeMixin {
    @Unique private static final String ANIMATE = "animate(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;"
            + "Lorg/openysm/showcase/internal/compat/touhoulittlemaid/fabric/client/TsumugiMaidRenderAccess;F)V";
    @Unique private long showcase$animationStart;

    @Inject(method = ANIMATE, at = @At("HEAD"))
    private void showcase$startAnimationTime(CallbackInfo ignored) {
        if (CrowdBenchProbe.REAL_MODELS && CrowdBenchProbe.isMeasuring()) showcase$animationStart = System.nanoTime();
    }

    @Inject(method = ANIMATE, at = @At("RETURN"))
    private void showcase$animationTime(CallbackInfo ignored) {
        if (showcase$animationStart != 0) {
            CrowdBenchProbe.animation(System.nanoTime() - showcase$animationStart);
            showcase$animationStart = 0;
        }
    }
}
