package org.openysm.showcase.fabric.mixin.client;

import net.minecraft.client.player.AbstractClientPlayer;
import org.openysm.showcase.config.GeneralConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** HMI 6.0.0 and 6.0.1 consult this hand-off hook before forcing both hands and replacing the vanilla pose. */
@Pseudo
@Mixin(targets = "com.holdmylua.source.compat.ImmersiveEatingCompat", remap = false)
abstract class HmiHandPassMixin {
    @Inject(method = "handlesHands(Lnet/minecraft/client/player/AbstractClientPlayer;)Z", at = @At("HEAD"),
            cancellable = true, require = 0)
    private static void openysm_showcase$yieldHands(AbstractClientPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (GeneralConfig.DISABLE_EXTERNAL_FP_ANIM.get()) result.setReturnValue(true);
    }
}
