package org.openysm.showcase.internal.api.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.internal.api.network.fabric.YSMChannelImpl;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class YSMChannel {

    private YSMChannel() {
    }

    public static void registerPayload(Identifier channelId) {
        YSMChannelImpl.registerPayload(channelId);
    }

    public static <T> void register(int discriminator, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder, Function<FriendlyByteBuf, T> decoder, PacketDirection direction) {
        YSMChannelImpl.register(discriminator, type, encoder, decoder, direction);
    }

    public static boolean canSendToClientPlayer(ServerPlayer player) {
        return YSMChannelImpl.canSendToClientPlayer(player);
    }

    public static void sendToClientPlayer(Object packet, ServerPlayer player) {
        YSMChannelImpl.sendToClientPlayer(packet, player);
    }

    public static void sendToAll(MinecraftServer server, Object packet) {
        YSMChannelImpl.sendToAll(server, packet);
    }

    public static void sendToTrackingEntity(Object packet, Entity entity) {
        YSMChannelImpl.sendToTrackingEntity(packet, entity);
    }

    public static void sendToTrackingEntityAndSelf(Object packet, Player player) {
        YSMChannelImpl.sendToTrackingEntityAndSelf(packet, player);
    }

    public static Packet<?> toClientboundPacket(Object packet) {
        return YSMChannelImpl.toClientboundPacket(packet);
    }

    public static List<Packet<?>> toClientboundPackets(Object packet) {
        return YSMChannelImpl.toClientboundPackets(packet);
    }

}
