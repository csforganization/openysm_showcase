package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.test.WireTap;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionMixin {
    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void showcase$sent(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (packet instanceof ServerboundCustomPayloadPacket custom && WireTap.withholdDirectoryReply(custom)) {
            ci.cancel();
            return;
        }
        if (packet instanceof ServerboundCustomPayloadPacket custom && custom.payload() instanceof LookProtocol.ToServer look) {
            if (look.message() instanceof LookProtocol.Hello && WireTap.withholdHello()
                    || look.message() instanceof LookProtocol.Pull pull && WireTap.holdCutoverPull(pull)
                    || look.message() instanceof LookProtocol.Offer offer && WireTap.holdUploadOffer(offer)) {
                ci.cancel();
            } else {
                WireTap.outgoing(look.message());
            }
        }
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void showcase$received(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundCustomPayloadPacket custom) {
            WireTap.directoryOffer((Connection) (Object) this, custom);
        }
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> part : bundle.subPackets()) observe(part);
        } else observe(packet);
    }

    @org.spongepowered.asm.mixin.Unique
    private static void observe(Packet<?> packet) {
        if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof LookProtocol.ToClient look) {
            WireTap.incoming(look.message());
        }
    }
}
