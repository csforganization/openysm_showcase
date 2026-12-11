package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.processor.AnimationProcessor;
import org.openysm.showcase.publication.test.LodPlayerProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AnimationProcessor.class, remap = false)
abstract class LodPlayerAnimationMixin {
    @Inject(method = "tickAnimation(Lorg/openysm/showcase/geckolib3/core/event/predicate/AnimationEvent;"
            + "Lorg/openysm/showcase/geckolib3/core/molang/context/AnimationContext;ZZZ)V", at = @At("RETURN"))
    private void showcase$lodPlayerEvaluated(AnimationEvent<?> event, AnimationContext<?> context,
                                              boolean tick, boolean additional, boolean samplePose, CallbackInfo ignored) {
        LodPlayerProbe.evaluated(event, samplePose);
    }
}
