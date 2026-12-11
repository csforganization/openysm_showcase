package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.processor.AnimationProcessor;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AnimationProcessor.class, remap = false)
abstract class CrowdBenchPoseMixin {
    @Inject(method = "tickAnimation(Lorg/openysm/showcase/geckolib3/core/event/predicate/AnimationEvent;"
            + "Lorg/openysm/showcase/geckolib3/core/molang/context/AnimationContext;ZZ)V", at = @At("RETURN"))
    private void showcase$crowdBenchEvaluation(AnimationEvent<?> event, AnimationContext<?> context,
                                               boolean tick, boolean additional, CallbackInfo ignored) {
        // World maid evaluations run on the render thread. An ordinary skipped pose never reaches this hook.
        if (CrowdBenchProbe.isMeasuring() && context.geoInstance() instanceof ShowcaseMaidAnimatable maid) {
            CrowdBenchProbe.evaluated(maid, context, tick);
        }
    }
}
