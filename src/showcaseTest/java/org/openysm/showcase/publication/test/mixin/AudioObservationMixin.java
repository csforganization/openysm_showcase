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
        if ("fixture_pop".equals(soundName) && result.getReturnValue()
                && WireTap.isPublisher(entity.getEntity().getUUID())) {
            WireTap.observeSound();
        }
    }
}
