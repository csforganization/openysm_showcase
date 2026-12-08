package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Supplies a deterministic local skin-provider result without an external profile service. */
@Mixin(AbstractClientPlayer.class)
abstract class FixtureSkinMixin {
    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void supplySkin(CallbackInfoReturnable<PlayerSkin> result) {
        var player = (AbstractClientPlayer) (Object) this;
        var skin = WireTap.fixtureSkin(player.getUUID());
        if (skin != null) result.setReturnValue(skin);
    }
}
