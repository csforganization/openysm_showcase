package org.openysm.showcase.publication.test.mixin;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class MaidPacketObservationMixin {
    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void showcase$send(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (packet instanceof ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToServer look
                && !(look.message() instanceof LookProtocol.Hello)) {
            if (look.message() instanceof LookProtocol.MaidQuery query) {
                MaidFixtureClient.observeQuery(query.maid());
                return;
            }
            MaidFixtureClient.observeRequest();
            if (look.message() instanceof LookProtocol.UploadPart part) MaidFixtureClient.observeUploadHeader(part);
            if (look.message() instanceof LookProtocol.MaidForm
                    || look.message() instanceof LookProtocol.MaidValues values && values.configuration()) {
                MaidFixtureClient.observeConfigRequest();
            }
        }
    }

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void showcase$receive(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> part : bundle.subPackets()) showcase$observe(part);
        } else {
            showcase$observe(packet);
        }
    }

    @Unique
    private static void showcase$observe(Packet<?> packet) {
        if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToClient look
                && look.message() instanceof LookProtocol.MaidAppearance appearance) {
            MaidFixtureClient.observeAppearance(appearance);
        } else if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToClient look
                && look.message() instanceof LookProtocol.MaidState state) {
            MaidFixtureClient.observePlayback(state);
        } else if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToClient look
                && look.message() instanceof LookProtocol.ValueChanges changes && changes.controlled()) {
            MaidFixtureClient.observeValues(changes);
        } else if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToClient look
                && look.message() instanceof LookProtocol.MaidFormApplied form) {
            MaidFixtureClient.observeForm(form);
        } else if (packet instanceof ClientboundCustomPayloadPacket custom
                && custom.payload() instanceof LookProtocol.ToClient look
                && look.message() instanceof LookProtocol.PullPart part) {
            MaidFixtureClient.observePullHeader(part);
        }
    }
}
