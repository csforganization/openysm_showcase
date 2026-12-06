package org.openysm.showcase.publication.test.mixin;

import net.minecraft.gametest.framework.GameTestServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Allow the three named fixtures to connect to the official GameTest server. */
@Mixin(GameTestServer.class)
abstract class GameTestServerMixin {
    @Inject(method = "getMaxPlayers", at = @At("HEAD"), cancellable = true)
    private void showcase$playerLimit(CallbackInfoReturnable<Integer> result) {
        result.setReturnValue(3);
    }
}
