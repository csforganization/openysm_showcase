package org.openysm.showcase.fabric.mixin;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.publication.server.ShowcaseServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.List;

@Mixin(ServerEntity.class)
abstract class ServerEntityShowcaseMixin {
    @Shadow @Final private Entity entity;

    @Inject(method = "addPairing", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/level/ServerEntity;sendPairingData(Lnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V"),
            locals = LocalCapture.CAPTURE_FAILHARD)
    private void openysm_showcase$appendAppearance(ServerPlayer viewer, CallbackInfo ci,
                                                   List<Packet<? super ClientGamePacketListener>> packets) {
        // Spawn, synchronized entity data and the authorized look reach the same client-thread task.
        var appearance = ShowcaseServer.pairingAppearance(entity, viewer);
        if (appearance != null) packets.add(appearance);
    }
}
