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
            + "Lorg/openysm/showcase/geckolib3/core/molang/context/AnimationContext;ZZZ)V", at = @At("HEAD"))
    private void showcase$crowdBenchPose(AnimationEvent<?> event, AnimationContext<?> context,
                                         boolean tick, boolean additional, boolean samplePose, CallbackInfo ignored) {
        // Only the fixture's world maid animatables run here on the render thread, never player/preview work.
        if (samplePose && CrowdBenchProbe.isMeasuring() && context.geoInstance() instanceof ShowcaseMaidAnimatable maid) {
            var dispatcher = net.minecraft.client.Minecraft.getInstance().getEntityRenderDispatcher();
            CrowdBenchProbe.poseSample(dispatcher.distanceToSqr(maid.getEntity()));
        }
    }

    @Inject(method = "tickAnimation(Lorg/openysm/showcase/geckolib3/core/event/predicate/AnimationEvent;"
            + "Lorg/openysm/showcase/geckolib3/core/molang/context/AnimationContext;ZZZ)V", at = @At("RETURN"))
    private void showcase$crowdBenchTimeline(AnimationEvent<?> event, AnimationContext<?> context,
                                             boolean tick, boolean additional, boolean samplePose, CallbackInfo ignored) {
        if (context.geoInstance() instanceof ShowcaseMaidAnimatable maid) {
            CrowdBenchProbe.evaluated(maid, context, tick, samplePose);
        }
    }
}
