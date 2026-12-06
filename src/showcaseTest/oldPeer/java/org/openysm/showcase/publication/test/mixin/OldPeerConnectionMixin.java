package org.openysm.showcase.publication.test.mixin;

import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import org.openysm.showcase.publication.test.LegacyClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe decoded play payload IDs, including discarded types, without registering receivers. */
@Mixin(Connection.class)
abstract class OldPeerConnectionMixin {
    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void showcase$received(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundCustomPayloadPacket custom) {
            String namespace = custom.payload().type().id().getNamespace();
            if (namespace.equals("yes_steve_model") || namespace.equals("openysm_showcase")) {
                LegacyClient.receivedModelPayload();
            }
        }
    }
}
