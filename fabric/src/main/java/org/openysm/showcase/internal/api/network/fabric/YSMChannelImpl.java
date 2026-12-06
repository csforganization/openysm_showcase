package org.openysm.showcase.internal.api.network.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.model.ServerModelManager;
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
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.PacketDirection;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;

public final class YSMChannelImpl {

    private static final int FRAGMENT_DISCRIMINATOR = 255;
    private static final int FRAGMENT_DATA_SIZE = 30_000;
    private static final int MAX_FRAGMENT_COUNT = 128;
    private static final int MAX_IN_FLIGHT_TRANSFERS = 8;
    private static final int MAX_REASSEMBLED_SIZE = 2 * 1024 * 1024;
    private static final long FRAGMENT_TIMEOUT_NANOS = 30_000_000_000L;

    private static final Map<Integer, Codec<?>> CODECS_BY_ID = new HashMap<>();
    private static final Map<Class<?>, Integer> ID_BY_CLASS = new HashMap<>();
    private static final AttributeKey<Map<Integer, FragmentAccumulator>> INCOMING_FRAGMENTS =
            AttributeKey.valueOf("openysm_showcase_fragments");
    private static final AtomicInteger NEXT_TRANSFER_ID = new AtomicInteger();

    private static CustomPacketPayload.Type<YSMPayload> payloadType;

    private YSMChannelImpl() {
    }

    public static void init(Identifier id, String version) {
        payloadType = new CustomPacketPayload.Type<>(id);
        var codec = YSMPayload.codec(payloadType);
        PayloadTypeRegistry.serverboundPlay().register(payloadType, codec);
        PayloadTypeRegistry.clientboundPlay().register(payloadType, codec);
        ServerPlayNetworking.registerGlobalReceiver(payloadType, (payload, context) -> {
            ServerPlayer player = context.player();
            Connection connection = NetworkHandler.getPlayerConnection(player);
            if (connection != null) {
                dispatch(payload, new ServerPacketContext(player.level().getServer(), player, connection));
            }
        });
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
            YSMChannelClientImpl.init(payloadType);
        }
    }

    public static <T> void register(int discriminator, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder, Function<FriendlyByteBuf, T> decoder, BiConsumer<T, PacketContext> handler, PacketDirection direction) {
        if (discriminator < 0 || discriminator >= FRAGMENT_DISCRIMINATOR) {
            throw new IllegalArgumentException("Discriminator must be an unsigned byte below the reserved fragment id: " + discriminator);
        }
        if (CODECS_BY_ID.containsKey(discriminator) || ID_BY_CLASS.containsKey(type)) {
            throw new IllegalArgumentException("Duplicate YSM packet registration: " + discriminator + " (" + type + ")");
        }
        CODECS_BY_ID.put(discriminator, new Codec<>(type, encoder, decoder, handler, direction));
        ID_BY_CLASS.put(type, discriminator);
    }

    public static void dispatch(YSMPayload payload, PacketContext context) {
        dispatch(payload.data(), context, false);
    }

    private static void dispatch(byte[] bytes, PacketContext context, boolean reassembled) {
        if (bytes.length == 0) {
            return;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            int discriminator = buf.readUnsignedByte();
            if (discriminator == FRAGMENT_DISCRIMINATOR) {
                if (!reassembled && NetworkHandler.supportsModelSyncFragments(context.getConnection())) {
                    FragmentPacket fragment = FragmentPacket.decode(buf);
                    if (!buf.isReadable()) {
                        handleFragment(fragment, context);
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
            if (reassembled ? !modelSync : modelSync && bytes.length > FRAGMENT_DATA_SIZE) {
                return;
            }
            codec.dispatch(buf, context);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | DecoderException e) {
            OpenYsmShowcase.LOGGER.debug("Ignoring malformed YSM packet", e);
        } finally {
            buf.release();
        }
    }

    public static Connection getClientConnection() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT ? YSMChannelClientImpl.getConnection() : null;
    }

    public static void sendToServer(Connection connection, Object packet) {
        if (payloadType == null || FabricLoader.getInstance().getEnvironmentType() != EnvType.CLIENT
                || (!(packet instanceof C2SVersionCheckPacket) && !NetworkHandler.isConnectionValid(connection))
                || !YSMChannelClientImpl.canSend(connection, payloadType)) {
            return;
        }
        YSMPayload payload = encode(packet, PacketDirection.PLAY_TO_SERVER);
        for (YSMPayload part : packet instanceof C2SModelSyncPayload ? fragment(payload) : List.of(payload)) {
            connection.send(new ServerboundCustomPayloadPacket(part));
        }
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

    public static void sendToAll(Object packet) {
        MinecraftServer server = ServerModelManager.getCurrentServer();
        if (server != null) {
            sendToRecipients(packet, PlayerLookup.all(server), null);
        }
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
        List<Packet<?>> packets = new ArrayList<>(parts.size());
        for (YSMPayload part : parts) {
            packets.add(new ClientboundCustomPayloadPacket(part));
        }
        return packets;
    }

    public static Packet<?> toServerboundPacket(Object packet) {
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.CLIENT) {
            throw new IllegalStateException("toServerboundPacket can only be invoked from the client environment");
        }
        return new ServerboundCustomPayloadPacket(encode(packet, PacketDirection.PLAY_TO_SERVER));
    }

    private static List<YSMPayload> encodeClientbound(Object packet) {
        YSMPayload payload = encode(packet, PacketDirection.PLAY_TO_CLIENT);
        return packet instanceof S2CModelSyncPayload ? fragment(payload) : List.of(payload);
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

    private static List<YSMPayload> fragment(YSMPayload payload) {
        byte[] data = payload.data();
        if (data.length <= FRAGMENT_DATA_SIZE) {
            return List.of(payload);
        }
        if (data.length > MAX_REASSEMBLED_SIZE) {
            throw new IllegalArgumentException("Fragmented YSM packet exceeds maximum size");
        }
        int transferId = NEXT_TRANSFER_ID.incrementAndGet();
        int count = (data.length + FRAGMENT_DATA_SIZE - 1) / FRAGMENT_DATA_SIZE;
        List<YSMPayload> parts = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int from = index * FRAGMENT_DATA_SIZE;
            int to = Math.min(from + FRAGMENT_DATA_SIZE, data.length);
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeByte(FRAGMENT_DISCRIMINATOR);
                FragmentPacket.encode(new FragmentPacket(transferId, index, count, Arrays.copyOfRange(data, from, to)), buf);
                parts.add(copyPayload(buf));
            } finally {
                buf.release();
            }
        }
        return parts;
    }

    private static void handleFragment(FragmentPacket packet, PacketContext context) {
        if (packet.fragmentCount() <= 0 || packet.fragmentCount() > MAX_FRAGMENT_COUNT
                || packet.fragmentIndex() < 0 || packet.fragmentIndex() >= packet.fragmentCount()) {
            return;
        }
        Channel channel = ((ConnectionAccessor) context.getConnection()).openysm_showcase$getChannel();
        if (channel == null || !channel.isActive()) {
            return;
        }
        Attribute<Map<Integer, FragmentAccumulator>> attribute = channel.attr(INCOMING_FRAGMENTS);
        Map<Integer, FragmentAccumulator> transfers = attribute.get();
        if (transfers == null) {
            Map<Integer, FragmentAccumulator> newTransfers = new HashMap<>();
            transfers = attribute.setIfAbsent(newTransfers);
            if (transfers == null) {
                transfers = newTransfers;
                channel.closeFuture().addListener(ignored -> attribute.set(null));
            }
        }
        byte[] complete;
        long now = System.nanoTime();
        synchronized (transfers) {
            transfers.entrySet().removeIf(entry -> now - entry.getValue().lastUpdateNanos > FRAGMENT_TIMEOUT_NANOS);
            FragmentAccumulator accumulator = transfers.get(packet.transferId());
            if (accumulator == null) {
                if (transfers.size() >= MAX_IN_FLIGHT_TRANSFERS) {
                    return;
                }
                accumulator = new FragmentAccumulator(packet.fragmentCount());
                transfers.put(packet.transferId(), accumulator);
            }
            try {
                complete = accumulator.add(packet, now);
            } catch (IllegalArgumentException malformed) {
                transfers.remove(packet.transferId());
                return;
            }
            if (complete != null) {
                transfers.remove(packet.transferId());
            }
        }
        if (complete != null) {
            dispatch(complete, context, true);
        }
    }

    private record FragmentPacket(int transferId, int fragmentIndex, int fragmentCount, byte[] data) {
        private static void encode(FragmentPacket packet, FriendlyByteBuf buf) {
            buf.writeVarInt(packet.transferId);
            buf.writeVarInt(packet.fragmentIndex);
            buf.writeVarInt(packet.fragmentCount);
            buf.writeByteArray(packet.data);
        }

        private static FragmentPacket decode(FriendlyByteBuf buf) {
            return new FragmentPacket(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readByteArray(FRAGMENT_DATA_SIZE));
        }
    }

    private static final class FragmentAccumulator {
        private final byte[][] fragments;
        private int received;
        private int totalSize;
        private long lastUpdateNanos;

        private FragmentAccumulator(int fragmentCount) {
            this.fragments = new byte[fragmentCount][];
        }

        private byte[] add(FragmentPacket packet, long now) {
            if (packet.fragmentCount() != fragments.length) {
                throw new IllegalArgumentException("Inconsistent YSM fragment metadata");
            }
            lastUpdateNanos = now;
            if (fragments[packet.fragmentIndex()] == null) {
                fragments[packet.fragmentIndex()] = packet.data();
                received++;
                totalSize += packet.data().length;
                if (totalSize > MAX_REASSEMBLED_SIZE) {
                    throw new IllegalArgumentException("Fragmented YSM packet exceeds maximum size");
                }
            }
            if (received != fragments.length) {
                return null;
            }
            byte[] complete = new byte[totalSize];
            int offset = 0;
            for (byte[] fragment : fragments) {
                System.arraycopy(fragment, 0, complete, offset, fragment.length);
                offset += fragment.length;
            }
            return complete;
        }
    }
}
