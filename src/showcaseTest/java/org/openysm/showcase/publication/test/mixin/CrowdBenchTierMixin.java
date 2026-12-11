package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShowcaseMaidAnimatable.class, remap = false)
abstract class CrowdBenchTierMixin {
    @Unique private static final String ANIMATE = "animate(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;"
            + "Lorg/openysm/showcase/internal/compat/touhoulittlemaid/fabric/client/TsumugiMaidRenderAccess;Z)V";
    @Unique private long showcase$animationStart;

    // Ignore the inaccessible access adapter argument; capture the exact tier sent to scheduling.
    @Inject(method = ANIMATE, at = @At("HEAD"))
    private void showcase$animationTier(LivingEntityRenderState state, @org.spongepowered.asm.mixin.injection.Coerce Object access,
                                        boolean reducedPose, CallbackInfo ignored) {
        CrowdBenchProbe.poseTier(state.distanceToCameraSq, reducedPose);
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
