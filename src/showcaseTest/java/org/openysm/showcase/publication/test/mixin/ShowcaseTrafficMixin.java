package org.openysm.showcase.publication.test.mixin;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe all Showcase payload IDs, including unknown payloads discarded by vanilla. */
@Mixin(Connection.class)
abstract class ShowcaseTrafficMixin {
    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void showcase$checkSend(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (packet instanceof ServerboundCustomPayloadPacket custom) showcase$recordTraffic(custom.payload());
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void showcase$checkReceive(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> part : bundle.subPackets()) showcase$recordPacket(part);
        } else showcase$recordPacket(packet);
    }

    @Unique
    private static void showcase$recordPacket(Packet<?> packet) {
        if (packet instanceof ClientboundCustomPayloadPacket custom) showcase$recordTraffic(custom.payload());
    }

    @Unique
    private static void showcase$recordTraffic(CustomPacketPayload payload) {
        var id = payload.type().id();
        if ("openysm_showcase".equals(id.getNamespace()) && "unmatched".equals(System.getProperty("showcase.test.stage"))) {
            System.err.println("UNEXPECTED SHOWCASE TRAFFIC " + id);
        }
    }
}
