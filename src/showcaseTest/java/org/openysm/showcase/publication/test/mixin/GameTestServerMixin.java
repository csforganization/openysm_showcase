package org.openysm.showcase.publication.test.mixin;

import net.minecraft.gametest.framework.GameTestServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Set the player limit to the isolated fixture's declared peer count. */
@Mixin(GameTestServer.class)
abstract class GameTestServerMixin {
    @Inject(method = "getMaxPlayers", at = @At("HEAD"), cancellable = true)
    private void showcase$playerLimit(CallbackInfoReturnable<Integer> result) {
        result.setReturnValue(Math.clamp(System.getProperty("showcase.test.roles", "Publisher,ViewerA,ViewerB")
                .split(",").length, 3, 6));
    }
}
