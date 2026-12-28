package org.openysm.showcase.network.message;

import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.network.NetworkHandler;

/** A reload can supersede an offer before the client has received the corresponding listing. */
public record S2CModelSyncPayload(long exchange, boolean offer, byte[] data) {
    // Discriminator, exchange and operation also count toward the reassembled packet limit.
    public static final int HEADER_BYTES = 1 + Long.BYTES + 1;
    public static final int MAX_LISTING = NetworkHandler.MAX_DIRECTORY_PAYLOAD - HEADER_BYTES;

    public S2CModelSyncPayload {
        if (exchange <= 0 || data.length == 0 || data.length > (offer ? C2SModelSyncPayload.MAX_REPLY : MAX_LISTING)) {
            throw new IllegalArgumentException("Invalid directory payload");
        }
    }

    public static void encode(S2CModelSyncPayload message, FriendlyByteBuf buf) {
        buf.writeLong(message.exchange);
        buf.writeBoolean(message.offer);
        buf.writeBytes(message.data);
    }

    public static S2CModelSyncPayload decode(FriendlyByteBuf buf) {
        long exchange = buf.readLong();
        int operation = buf.readUnsignedByte();
        if (operation > 1 || buf.readableBytes() > (operation == 1 ? C2SModelSyncPayload.MAX_REPLY : MAX_LISTING)) {
            throw new IllegalArgumentException("Invalid directory operation");
        }
        byte[] data = new byte[buf.readableBytes()];
        buf.readBytes(data);
        return new S2CModelSyncPayload(exchange, operation == 1, data);
    }
}
