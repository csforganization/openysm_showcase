package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.core.processor.AnimationProcessor;
import org.openysm.showcase.molang.runtime.binding.ValueConversions;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sample the variables written by the stock controller on its evaluation thread. */
@Mixin(AnimationProcessor.class)
abstract class AnimationObservationMixin {
    private static final boolean MODEL_MOTION = Boolean.getBoolean("showcase.test.modelMotion");

    @Inject(method = "tickAnimation", at = @At("TAIL"))
    private void showcase$observeEvaluation(AnimationEvent<?> event, AnimationContext<?> context,
                                            boolean tick, boolean additional, boolean samplePose, CallbackInfo ci) {
        if (!WireTap.isPublisher(context.geoInstance().getEntity().getUUID())) return;
        if (MODEL_MOTION && context.geoInstance() instanceof org.openysm.showcase.capability.PlayerCapability player
                && player.isModelReady()) {
            String action = "";
            String main = "";
            int graph = 1;
            for (var controller : player.getAnimationData().getAnimationControllers()) {
                String playing = controller.getCurrentAnimation();
                graph = 31 * graph + playing.hashCode();
                if (controller.getName().equals("player.main")) main = playing;
                if (player.isModelSwitching() && playing.endsWith(" -> " + player.getSelectedModelId())) {
                    action = player.getSelectedModelId();
                }
            }
            var query = (org.openysm.showcase.geckolib3.core.molang.variable.entity.EntityVariable)
                    org.openysm.showcase.geckolib3.core.molang.builtin.QueryBinding.INSTANCE.getProperty("ground_speed");
            @SuppressWarnings("unchecked") var entityContext = (AnimationContext<net.minecraft.world.entity.Entity>) context;
            float speed = ((Number) query.evaluate(entityContext)).floatValue();
            WireTap.observeMotion(action, graph, main, event.getLimbSwingAmount(), speed);
        }
        var storage = context.scopedStorage();
        WireTap.observeAnimation(number(storage.getScoped(StringPool.getName("fixture_entry"))),
                number(storage.getScoped(StringPool.getName("fixture_exit"))),
                number(storage.getScoped(StringPool.getName("fixture_running"))),
                number(storage.getScoped(StringPool.getName("fixture_timeline"))),
                number(storage.getScoped(StringPool.getName("fixture_next_unit"))),
                number(storage.getScoped(StringPool.getName("fixture_sync"))),
                Boolean.TRUE.equals(storage.getScoped(StringPool.getName("fixture_particle"))),
                ValueConversions.asString(storage.getScoped(StringPool.getName("fixture_radio"))));
    }

    private static float number(Object value) {
        return value instanceof Number number ? number.floatValue() : Float.NaN;
    }
}
