package org.openysm.showcase.fabric.mixin.maid;

import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidAISoundInstance", remap = false)
public abstract class MaidAiVoiceMixin extends EntityBoundSoundInstance {
    @Unique private TamableAnimal openysm_showcase$maid;

    protected MaidAiVoiceMixin(SoundEvent sound, SoundSource source, float volume, float pitch, Entity entity, long seed) {
        super(sound, source, volume, pitch, entity, seed);
    }

    @Inject(require = 0, method = "<init>(Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;[B)V", at = @At("RETURN"))
    private void openysm_showcase$captureMaid(@Coerce Object source, byte[] audio, CallbackInfo ci) {
        if (source instanceof TamableAnimal maid) openysm_showcase$maid = maid;
    }

    @Override
    public boolean canPlaySound() {
        var maid = openysm_showcase$maid;
        return super.canPlaySound() && (maid == null || !ShowcaseMaidClient.suppressVoice(maid));
    }
}
