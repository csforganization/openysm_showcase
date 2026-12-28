package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.DeltaTracker;
import org.openysm.showcase.publication.test.FirstPersonProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only installed in the first-person test client, never in the distributed mod. */
@Mixin(DeltaTracker.Timer.class)
abstract class FirstPersonClockProbe {
    @Shadow private float deltaTicks;

    @Inject(method = "advanceGameTime", at = @At(value = "FIELD", ordinal = 0, shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/DeltaTracker$Timer;deltaTicks:F"))
    private void boundCatchUp(long now, CallbackInfoReturnable<Integer> cir) {
        // Bound the increment before vanilla adds it to the partial-tick accumulator.
        // Keep real time, the integrated server, poses and rendering code unchanged.
        deltaTicks = FirstPersonProbe.sampleDelta(deltaTicks);
    }
}
