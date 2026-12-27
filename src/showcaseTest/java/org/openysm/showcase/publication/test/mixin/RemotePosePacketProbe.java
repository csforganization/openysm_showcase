package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.publication.test.RemotePoseClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Hold only the tracked test player's ground flag during the second observation. */
@Mixin(ClientPacketListener.class)
abstract class RemotePosePacketProbe {
    @Redirect(method = {"handleMoveEntity", "handleEntityPositionSync", "handleTeleportEntity"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;setOnGround(Z)V"), require = 3)
    private void delayGround(Entity entity, boolean onGround) {
        if (!RemotePoseClient.delayGround(entity, onGround)) entity.setOnGround(onGround);
    }
}
