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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.network.PacketDirection;
import org.openysm.showcase.internal.api.network.YSMChannel;

import java.util.List;

public final class NetworkHandler {

    public static final String VERSION = "1";
    public static final Identifier CHANNEL_ID = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "directory_v1");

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

    public static boolean isClientConnected() {
        return isConnectionValid(YSMChannel.getClientConnection());
    }

    public static boolean isConnectionValid(@Nullable Connection connection) {
        Channel channel = getActiveChannel(connection);
        return channel != null && Boolean.TRUE.equals(channel.attr(DIRECTORY_NEGOTIATED).get());
    }

    private static @Nullable Channel getActiveChannel(@Nullable Connection connection) {
        return connection != null && connection.isConnected() ? ((ConnectionAccessor) connection).openysm_showcase$getChannel() : null;
    }

    public static void init() {
        YSMChannel.init(CHANNEL_ID, VERSION);
        YSMChannel.register(1, S2CModelSyncPayload.class, S2CModelSyncPayload::encode, S2CModelSyncPayload::decode, S2CModelSyncPayload::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(2, C2SModelSyncPayload.class, C2SModelSyncPayload::encode, C2SModelSyncPayload::decode, C2SModelSyncPayload::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(3, S2CExecuteMolangPacket.class, S2CExecuteMolangPacket::encode, S2CExecuteMolangPacket::decode, S2CExecuteMolangPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(4, S2CSetModelAndTexturePacket.class, S2CSetModelAndTexturePacket::encode, S2CSetModelAndTexturePacket::decode, S2CSetModelAndTexturePacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(5, C2SRequestSwitchModelPacket.class, C2SRequestSwitchModelPacket::encode, C2SRequestSwitchModelPacket::decode, C2SRequestSwitchModelPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(6, S2CSyncAuthModelsPacket.class, S2CSyncAuthModelsPacket::encode, S2CSyncAuthModelsPacket::decode, S2CSyncAuthModelsPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(7, C2SPlayAnimationPacket.class, C2SPlayAnimationPacket::encode, C2SPlayAnimationPacket::decode, C2SPlayAnimationPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(8, S2CSyncStarModelsPacket.class, S2CSyncStarModelsPacket::encode, S2CSyncStarModelsPacket::decode, S2CSyncStarModelsPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(9, C2SSetStarModelPacket.class, C2SSetStarModelPacket::encode, C2SSetStarModelPacket::decode, C2SSetStarModelPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(15, C2SCompleteFeedbackPacket.class, C2SCompleteFeedbackPacket::encode, C2SCompleteFeedbackPacket::decode, C2SCompleteFeedbackPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(16, S2CSyncProjectileModelPacket.class, S2CSyncProjectileModelPacket::encode, S2CSyncProjectileModelPacket::decode, S2CSyncProjectileModelPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(17, C2SRequestExecuteMolangPacket.class, C2SRequestExecuteMolangPacket::encode, C2SRequestExecuteMolangPacket::decode, C2SRequestExecuteMolangPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(18, C2SSyncAnimationExpressionPacket.class, C2SSyncAnimationExpressionPacket::encode, C2SSyncAnimationExpressionPacket::decode, C2SSyncAnimationExpressionPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(19, S2CSyncAnimationExpressionPacket.class, S2CSyncAnimationExpressionPacket::encode, S2CSyncAnimationExpressionPacket::decode, S2CSyncAnimationExpressionPacket::handleCapability, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(21, S2CSyncPlayerStatePacket.class, S2CSyncPlayerStatePacket::encode, S2CSyncPlayerStatePacket::decode, S2CSyncPlayerStatePacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(22, S2CSyncVehicleModelPacket.class, S2CSyncVehicleModelPacket::encode, S2CSyncVehicleModelPacket::decode, S2CSyncVehicleModelPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(23, C2SSwingArmPacket.class, C2SSwingArmPacket::encode, C2SSwingArmPacket::decode, C2SSwingArmPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(51, S2CVersionCheckPacket.class, S2CVersionCheckPacket::encode, S2CVersionCheckPacket::decode, S2CVersionCheckPacket::handle, PacketDirection.PLAY_TO_CLIENT);
        YSMChannel.register(52, C2SVersionCheckPacket.class, C2SVersionCheckPacket::encode, C2SVersionCheckPacket::decode, C2SVersionCheckPacket::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(75, C2SCatalogRequest.class, C2SCatalogRequest::encode, C2SCatalogRequest::decode, C2SCatalogRequest::handle, PacketDirection.PLAY_TO_SERVER);
        YSMChannel.register(76, S2CCatalogPart.class, S2CCatalogPart::encode, S2CCatalogPart::decode, S2CCatalogPart::handle, PacketDirection.PLAY_TO_CLIENT);
    }

    public static void sendToServer(Object obj) {
        sendToServer(YSMChannel.getClientConnection(), obj);
    }

    public static void sendToServer(@Nullable Connection connection, Object obj) {
        if (isConnectionValid(connection)) {
            YSMChannel.sendToServer(connection, obj);
        }
    }

    public static void sendVersionCheck(Connection connection) {
        YSMChannel.sendToServer(connection, new C2SVersionCheckPacket());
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

    public static void sendToAll(Object obj) {
        YSMChannel.sendToAll(obj);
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

    public static Packet<?> toServerboundPacket(Object obj) {
        return YSMChannel.toServerboundPacket(obj);
    }
}
