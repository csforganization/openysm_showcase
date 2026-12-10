package org.openysm.showcase.internal.api.network.fabric.client;

import org.openysm.showcase.mixin.ConnectionAccessor;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.network.fabric.YSMChannelImpl;
import org.openysm.showcase.internal.api.network.fabric.YSMPayload;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SVersionCheckPacket;
import org.openysm.showcase.network.message.ClientDirectoryPackets;

@Environment(EnvType.CLIENT)
public final class YSMChannelClientImpl {

    private static final AttributeKey<Boolean> CHANNEL_ADVERTISED = AttributeKey.valueOf("openysm_showcase_channel_advertised");

    private YSMChannelClientImpl() {
    }

    public static void registerReceiver() {
        ClientPlayNetworking.registerGlobalReceiver(YSMChannelImpl.payloadType(), (payload, context) ->
                YSMChannelImpl.dispatch(payload, new ClientPacketContext(context.client(), context.player().connection.getConnection()),
                        ClientDirectoryPackets::receive));
    }

    public static boolean isClientConnected() {
        return NetworkHandler.isConnectionValid(getConnection());
    }

    public static void sendToServer(Object packet) {
        sendToServer(getConnection(), packet);
    }

    public static void sendToServer(@Nullable Connection connection, Object packet) {
        if (NetworkHandler.isConnectionValid(connection)) send(connection, packet);
    }

    public static void sendVersionCheck(Connection connection) {
        send(connection, new C2SVersionCheckPacket());
    }

    private static void send(Connection connection, Object packet) {
        if (!canSend(connection, YSMChannelImpl.payloadType())) return;
        for (YSMPayload part : YSMChannelImpl.encodeServerbound(packet)) {
            connection.send(new ServerboundCustomPayloadPacket(part));
        }
    }

    private static @Nullable Connection getConnection() {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        return listener == null ? null : listener.getConnection();
    }

    private static boolean canSend(@Nullable Connection connection, CustomPacketPayload.Type<YSMPayload> type) {
        if (connection == null || !connection.isConnected()) {
            return false;
        }
        Connection current = getConnection();
        Channel channel = ((ConnectionAccessor) connection).openysm_showcase$getChannel();
        if (current == connection) {
            boolean advertised = ClientPlayNetworking.canSend(type);
            if (channel != null) {
                channel.attr(CHANNEL_ADVERTISED).set(advertised);
            }
            return advertised;
        }
        // The sync worker may still hold the current play connection while there is no LocalPlayer.
        return current == null && channel != null && connection.getPacketListener() instanceof ClientPacketListener
                && Boolean.TRUE.equals(channel.attr(CHANNEL_ADVERTISED).get());
    }
}
