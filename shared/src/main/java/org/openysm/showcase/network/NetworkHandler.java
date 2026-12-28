package org.openysm.showcase.network;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.mixin.ServerCommonPacketListenerImplAccessor;
import org.openysm.showcase.network.message.*;
import io.netty.channel.Channel;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.network.PacketDirection;
import org.openysm.showcase.internal.api.network.YSMChannel;

import java.util.List;

public final class NetworkHandler {

    // The directory negotiates independently of public appearances. Both channels must
    // change at the 1.2.6 boundary, including when the player only uses local models.
    public static final String VERSION = "3";
    public static final int MAX_DIRECTORY_PAYLOAD = 2 * 1024 * 1024;
    public static final Identifier CHANNEL_ID = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "directory_v" + VERSION);

    private static final AttributeKey<Boolean> DIRECTORY_NEGOTIATED = AttributeKey.valueOf("openysm_showcase_directory_negotiated");
    private static final AttributeKey<Boolean> SERVER_VERSION_SENT = AttributeKey.valueOf("openysm_showcase_server_version_sent");

    public static boolean negotiateChannel(Connection connection, String version) {
        Channel channel = getActiveChannel(connection);
        return VERSION.equals(version) && channel != null && channel.attr(DIRECTORY_NEGOTIATED).compareAndSet(null, true);
    }

    public static boolean supportsModelSyncFragments(@Nullable Connection connection) {
        return isConnectionValid(connection);
    }

    public static @Nullable Connection getPlayerConnection(ServerPlayer player) {
        return player.connection == null ? null
                : ((ServerCommonPacketListenerImplAccessor) (Object) player.connection).openysm_showcase$getConnection();
    }

    public static boolean isPlayerConnected(ServerPlayer player) {
        return isConnectionValid(getPlayerConnection(player));
    }

    public static boolean isConnectionValid(@Nullable Connection connection) {
        Channel channel = getActiveChannel(connection);
        return channel != null && Boolean.TRUE.equals(channel.attr(DIRECTORY_NEGOTIATED).get());
    }

    private static @Nullable Channel getActiveChannel(@Nullable Connection connection) {
        return connection != null && connection.isConnected() ? ((ConnectionAccessor) connection).openysm_showcase$getChannel() : null;
    }

    public static void registerPayload() {
        YSMChannel.registerPayload(CHANNEL_ID);
        YSMChannel.register(1, S2CModelSyncPayload.class, S2CModelSyncPayload::encode, S2CModelSyncPayload::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(2, C2SModelSyncPayload.class, C2SModelSyncPayload::encode, C2SModelSyncPayload::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(3, S2CExecuteMolangPacket.class, S2CExecuteMolangPacket::encode, S2CExecuteMolangPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(4, S2CSetModelAndTexturePacket.class, S2CSetModelAndTexturePacket::encode, S2CSetModelAndTexturePacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(5, C2SRequestSwitchModelPacket.class, C2SRequestSwitchModelPacket::encode, C2SRequestSwitchModelPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(7, C2SPlayAnimationPacket.class, C2SPlayAnimationPacket::encode, C2SPlayAnimationPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(8, S2CSyncStarModelsPacket.class, S2CSyncStarModelsPacket::encode, S2CSyncStarModelsPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(9, C2SSetStarModelPacket.class, C2SSetStarModelPacket::encode, C2SSetStarModelPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(15, C2SCompleteFeedbackPacket.class, C2SCompleteFeedbackPacket::encode, C2SCompleteFeedbackPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(16, S2CSyncProjectileModelPacket.class, S2CSyncProjectileModelPacket::encode, S2CSyncProjectileModelPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(17, C2SRequestExecuteMolangPacket.class, C2SRequestExecuteMolangPacket::encode, C2SRequestExecuteMolangPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(18, C2SSyncAnimationExpressionPacket.class, C2SSyncAnimationExpressionPacket::encode, C2SSyncAnimationExpressionPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(19, S2CSyncAnimationExpressionPacket.class, S2CSyncAnimationExpressionPacket::encode, S2CSyncAnimationExpressionPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(21, S2CSyncPlayerStatePacket.class, S2CSyncPlayerStatePacket::encode, S2CSyncPlayerStatePacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(22, S2CSyncVehicleModelPacket.class, S2CSyncVehicleModelPacket::encode, S2CSyncVehicleModelPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(23, C2SSwingArmPacket.class, C2SSwingArmPacket::encode, C2SSwingArmPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(51, S2CVersionCheckPacket.class, S2CVersionCheckPacket::encode, S2CVersionCheckPacket::decode, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(52, C2SVersionCheckPacket.class, C2SVersionCheckPacket::encode, C2SVersionCheckPacket::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(75, C2SCatalogRequest.class, C2SCatalogRequest::encode, C2SCatalogRequest::decode, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(76, S2CCatalogPart.class, S2CCatalogPart::encode, S2CCatalogPart::decode, PacketDirection.PLAY_TO_CLIENT);
    }

    public static void sendServerVersionCheck(ServerPlayer player, boolean retry) {
        Channel channel = getActiveChannel(getPlayerConnection(player));
        if (channel == null || !YSMChannel.canSendToClientPlayer(player)) {
            return;
        }
        Attribute<Boolean> sent = channel.attr(SERVER_VERSION_SENT);
        if (sent.compareAndSet(null, true) || retry) {
            YSMChannel.sendToClientPlayer(new S2CVersionCheckPacket(), player);
        }
    }

    public static void sendToClientPlayer(Object obj, Player player) {
        YSMChannel.sendToClientPlayer(obj, (ServerPlayer) player);
    }

    public static void sendToAll(MinecraftServer server, Object obj) {
        YSMChannel.sendToAll(server, obj);
    }

    public static void sendToTrackingEntity(Object obj, Entity entity) {
        YSMChannel.sendToTrackingEntity(obj, entity);
    }

    public static void sendToTrackingEntityAndSelf(Object obj, Player player) {
        YSMChannel.sendToTrackingEntityAndSelf(obj, player);
    }

    public static Packet<?> toClientboundPacket(Object obj) {
        return YSMChannel.toClientboundPacket(obj);
    }

    public static List<Packet<?>> toClientboundPackets(Object obj) {
        return YSMChannel.toClientboundPackets(obj);
    }

}
