package org.openysm.showcase.fabric.mixin;

import org.openysm.showcase.publication.server.ShowcaseServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class PlayerListShowcaseMixin {
    @Inject(method = "sendPlayerPermissionLevel(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"))
    private void openysm_showcase$showcasePermissionChanged(ServerPlayer player, CallbackInfo ci) {
        ShowcaseServer.permissionsChanged(player);
    }
}
