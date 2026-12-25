package org.openysm.showcase.fabric.mixin.maid;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance", remap = false)
public abstract class MaidVoiceMixin {
    @Unique private TamableAnimal openysm_showcase$maid;

    @Inject(require = 0, method = "<init>(Lnet/minecraft/sounds/SoundEvent;Ljava/lang/String;"
            + "Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;Z)V", at = @At("RETURN"))
    private void openysm_showcase$captureMaid(SoundEvent sound, String id, @Coerce Object source, boolean testSound,
                                               CallbackInfo ci) {
        if (!testSound && source instanceof TamableAnimal maid) openysm_showcase$maid = maid;
    }

    @Inject(require = 0, method = "canPlaySound()Z", at = @At("RETURN"), cancellable = true)
    private void openysm_showcase$muteDuringMaidAction(CallbackInfoReturnable<Boolean> cir) {
        TamableAnimal maid = openysm_showcase$maid;
        if (cir.getReturnValueZ() && maid != null && ShowcaseMaidClient.suppressVoice(maid)) {
            cir.setReturnValue(false);
        }
    }
}
