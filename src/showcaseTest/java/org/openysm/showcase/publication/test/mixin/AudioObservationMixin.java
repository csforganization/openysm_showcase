package org.openysm.showcase.publication.test.mixin;

import java.util.function.Consumer;
import org.openysm.showcase.audio.AudioPlayerManager;
import org.openysm.showcase.audio.YSMTickableSoundInstance;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Count a real custom sound instance accepted and queued by the model audio player. */
@Mixin(AudioPlayerManager.class)
abstract class AudioObservationMixin {
    @Inject(method = "playSound", at = @At("RETURN"))
    private void showcase$acceptedSound(AnimatableEntity<?> entity, int soundId, String soundName,
                                        boolean forceReplace, Consumer<YSMTickableSoundInstance> callback,
                                        CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValue()) return;
        var source = entity.getEntity().getUUID();
        if ("fixture_pop".equals(soundName) && WireTap.isPublisher(source)) {
            WireTap.observeSound();
        } else if ("maid_fixture_hold".equals(soundName)) {
            WireTap.observeMaidSound(source);
        }
    }
}
