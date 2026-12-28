package org.openysm.showcase.internal.api.network.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SModelSyncPayload;
import org.openysm.showcase.network.message.C2SVersionCheckPacket;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.network.message.S2CSetModelAndTexturePacket;
import org.openysm.showcase.network.message.S2CSyncProjectileModelPacket;
import org.openysm.showcase.network.message.S2CSyncVehicleModelPacket;
import org.openysm.showcase.network.message.S2CVersionCheckPacket;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.handler.codec.DecoderException;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.PacketDirection;

import java.util.AbstractList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class YSMChannelImpl {

    private static final int FRAGMENT_DISCRIMINATOR = 255;
    private static final int FRAGMENT_DATA_SIZE = 30_000;
    private static final int FRAGMENT_HEADER_BYTES = 1 + Long.BYTES + 2 * Integer.BYTES;
    private static final int SINGLE_LISTING_BYTES = FRAGMENT_DATA_SIZE - S2CModelSyncPayload.HEADER_BYTES;

    private static final Map<Integer, Codec<?>> CODECS_BY_ID = new HashMap<>();
    private static final Map<Class<?>, Integer> ID_BY_CLASS = new HashMap<>();
    private static final AttributeKey<IncomingListing> INCOMING_LISTING =
            AttributeKey.valueOf("openysm_showcase_listing");

    private static CustomPacketPayload.Type<YSMPayload> payloadType;

    private YSMChannelImpl() {
    }

    public static void registerPayload(Identifier id) {
        payloadType = new CustomPacketPayload.Type<>(id);
        var codec = YSMPayload.codec(payloadType);
        PayloadTypeRegistry.serverboundPlay().register(payloadType, codec);
        PayloadTypeRegistry.clientboundPlay().register(payloadType, codec);
    }

    public static CustomPacketPayload.Type<YSMPayload> payloadType() {
        return java.util.Objects.requireNonNull(payloadType, "Register the directory payload before its receivers");
    }

    public static <T> void register(int discriminator, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder, Function<FriendlyByteBuf, T> decoder, PacketDirection direction) {
        if (discriminator < 0 || discriminator >= FRAGMENT_DISCRIMINATOR) {
            throw new IllegalArgumentException("Discriminator must be an unsigned byte below the reserved fragment id: " + discriminator);
        }
        if (CODECS_BY_ID.containsKey(discriminator) || ID_BY_CLASS.containsKey(type)) {
            throw new IllegalArgumentException("Duplicate YSM packet registration: " + discriminator + " (" + type + ")");
        }
        CODECS_BY_ID.put(discriminator, new Codec<>(type, encoder, decoder, direction));
        ID_BY_CLASS.put(type, discriminator);
    }

    public static void dispatch(YSMPayload payload, PacketContext context, BiConsumer<Object, PacketContext> receiver) {
        byte[] bytes = payload.data();
        if (bytes.length == 0) {
            return;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int discriminator = buf.readUnsignedByte();
            if (discriminator == FRAGMENT_DISCRIMINATOR) {
                if (context.isClientSide() && NetworkHandler.supportsModelSyncFragments(context.getConnection())) {
                    var listing = incomingListing(context.getConnection());
                    if (listing != null) {
                        var complete = listing.append(buf);
                        if (complete != null) receiver.accept(complete, context);
                    }
                }
                return;
            }
            PacketDirection direction = context.isClientSide() ? PacketDirection.PLAY_TO_CLIENT : PacketDirection.PLAY_TO_SERVER;
            Codec<?> codec = CODECS_BY_ID.get(discriminator);
            if (codec == null || codec.direction() != direction) {
                return;
            }
            Class<?> type = codec.type();
            boolean modelSync = type == S2CModelSyncPayload.class || type == C2SModelSyncPayload.class;
            boolean versionCheck = type == S2CVersionCheckPacket.class || type == C2SVersionCheckPacket.class;
            if (!versionCheck && !NetworkHandler.isConnectionValid(context.getConnection())) {
                return;
            }
            if (modelSync && bytes.length > FRAGMENT_DATA_SIZE) return;
            Object message = codec.decoder().apply(buf);
            if (message instanceof S2CModelSyncPayload sync) {
                var listing = incomingListing(context.getConnection());
                if (listing == null || !listing.accept(sync)) return;
            }
            receiver.accept(message, context);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | DecoderException e) {
            OpenYsmShowcase.LOGGER.debug("Ignoring malformed YSM packet", e);
        } finally {
            buf.release();
        }
    }

    public static List<YSMPayload> encodeServerbound(Object packet) {
        // Directory v3 clients acknowledge an offer and request windows. Only listings can span fragments.
        return List.of(encode(packet, PacketDirection.PLAY_TO_SERVER));
    }

    public static boolean canSendToClientPlayer(ServerPlayer player) {
        return payloadType != null && player.connection != null && player.connection.isAcceptingMessages()
                && ServerPlayNetworking.canSend(player, payloadType);
    }

    public static void sendToClientPlayer(Object packet, ServerPlayer player) {
        if (!canSendToClientPlayer(player)) return;
        if (!(packet instanceof S2CVersionCheckPacket) && !NetworkHandler.isPlayerConnected(player)) {
            // Initial entity tracking can run before the client has replied to the version offer.
            if (!(packet instanceof S2CSetModelAndTexturePacket || packet instanceof S2CSyncProjectileModelPacket
                    || packet instanceof S2CSyncVehicleModelPacket)) return;
            NetworkHandler.sendServerVersionCheck(player, false);
        }
        for (YSMPayload part : encodeClientbound(packet)) {
            ServerPlayNetworking.send(player, part);
        }
    }

    public static void sendToAll(MinecraftServer server, Object packet) {
        sendToRecipients(packet, PlayerLookup.all(server), null);
    }

    public static void sendToTrackingEntity(Object packet, Entity entity) {
        if (!entity.level().isClientSide()) {
            sendToRecipients(packet, PlayerLookup.tracking(entity), null);
        }
    }

    public static void sendToTrackingEntityAndSelf(Object packet, Player player) {
        if (player instanceof ServerPlayer self) {
            sendToRecipients(packet, PlayerLookup.tracking(self), self);
        }
    }

    private static void sendToRecipients(Object packet, Iterable<ServerPlayer> viewers, ServerPlayer self) {
        List<YSMPayload> parts = null;
        for (ServerPlayer viewer : viewers) {
            if (viewer != self && NetworkHandler.isPlayerConnected(viewer) && canSendToClientPlayer(viewer)) {
                if (parts == null) parts = encodeClientbound(packet);
                for (YSMPayload part : parts) ServerPlayNetworking.send(viewer, part);
            }
        }
        if (self != null && NetworkHandler.isPlayerConnected(self) && canSendToClientPlayer(self)) {
            if (parts == null) parts = encodeClientbound(packet);
            for (YSMPayload part : parts) ServerPlayNetworking.send(self, part);
        }
    }

    public static Packet<?> toClientboundPacket(Object packet) {
        return new ClientboundCustomPayloadPacket(encode(packet, PacketDirection.PLAY_TO_CLIENT));
    }

    public static List<Packet<?>> toClientboundPackets(Object packet) {
        List<YSMPayload> parts = encodeClientbound(packet);
        if (parts.size() == 1) return List.of(new ClientboundCustomPayloadPacket(parts.getFirst()));
        // The sender waits for each write. Do not materialize the rest of a large directory
        // before that write succeeds (or at all after a disconnect).
        return new AbstractList<>() {
            @Override public int size() { return parts.size(); }
            @Override public Packet<?> get(int index) { return new ClientboundCustomPayloadPacket(parts.get(index)); }
        };
    }

    private static List<YSMPayload> encodeClientbound(Object packet) {
        if (packet instanceof S2CModelSyncPayload sync && !sync.offer() && sync.data().length > SINGLE_LISTING_BYTES) {
            return fragment(sync);
        }
        return List.of(encode(packet, PacketDirection.PLAY_TO_CLIENT));
    }

    private static YSMPayload encode(Object packet, PacketDirection direction) {
        Integer id = ID_BY_CLASS.get(packet.getClass());
        if (id == null) {
            throw new IllegalStateException("Packet type not registered: " + packet.getClass());
        }
        Codec<?> codec = CODECS_BY_ID.get(id);
        if (codec.direction() != direction) {
            throw new IllegalArgumentException("Packet cannot be sent in direction " + direction + ": " + packet.getClass());
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeByte(id);
            codec.encode(packet, buf);
            return copyPayload(buf);
        } finally {
            buf.release();
        }
    }

    private static YSMPayload copyPayload(FriendlyByteBuf buf) {
        byte[] data = new byte[buf.readableBytes()];
        buf.readBytes(data);
        return new YSMPayload(payloadType, data);
    }

    private static List<YSMPayload> fragment(S2CModelSyncPayload listing) {
        byte[] data = listing.data();
        int count = (data.length + FRAGMENT_DATA_SIZE - 1) / FRAGMENT_DATA_SIZE;
        return new AbstractList<>() {
            @Override public int size() { return count; }

            @Override public YSMPayload get(int index) {
                int offset = Objects.checkIndex(index, count) * FRAGMENT_DATA_SIZE;
                int length = Math.min(data.length - offset, FRAGMENT_DATA_SIZE);
                byte[] frame = new byte[FRAGMENT_HEADER_BYTES + length];
                java.nio.ByteBuffer.wrap(frame).put((byte) FRAGMENT_DISCRIMINATOR).putLong(listing.exchange())
                        .putInt(data.length).putInt(offset).put(data, offset, length);
                return new YSMPayload(payloadType, frame);
            }
        };
    }

    private static IncomingListing incomingListing(Connection connection) {
        Channel channel = ((ConnectionAccessor) connection).openysm_showcase$getChannel();
        if (channel == null || !channel.isActive()) return null;
        Attribute<IncomingListing> attribute = channel.attr(INCOMING_LISTING);
        var listing = attribute.get();
        if (listing != null) return listing;
        listing = new IncomingListing();
        var existing = attribute.setIfAbsent(listing);
        if (existing != null) return existing;
        channel.closeFuture().addListener(ignored -> attribute.set(null));
        return listing;
    }

    /** TCP delivers a single ordered listing for each accepted offer. A new offer supersedes
     * partial data immediately. Late fragments cannot displace a newer in-progress listing. */
    private static final class IncomingListing {
        private long exchange;
        private byte[] data;
        private int received = -1;

        synchronized boolean accept(S2CModelSyncPayload sync) {
            if (sync.offer()) {
                if (sync.exchange() <= exchange) return false;
                exchange = sync.exchange();
                data = null;
                received = 0;
                return true;
            }
            if (sync.exchange() != exchange || received != 0) return false;
            received = -1;
            return true;
        }

        synchronized S2CModelSyncPayload append(FriendlyByteBuf buf) {
            if (received < 0 || buf.readLong() != exchange) return null;
            int length = buf.readInt();
            int offset = buf.readInt();
            if (length <= SINGLE_LISTING_BYTES || length > S2CModelSyncPayload.MAX_LISTING
                    || offset != received || offset >= length
                    || buf.readableBytes() != Math.min(length - offset, FRAGMENT_DATA_SIZE)) return null;
            if (data == null) data = new byte[length];
            if (data.length != length) return null;
            int bytes = buf.readableBytes();
            buf.readBytes(data, offset, bytes);
            received += bytes;
            if (received != length) return null;
            var complete = new S2CModelSyncPayload(exchange, false, data);
            data = null;
            received = -1;
            return complete;
        }
    }
}
