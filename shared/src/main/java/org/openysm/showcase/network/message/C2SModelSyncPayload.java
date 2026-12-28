package org.openysm.showcase.network.message;

import net.minecraft.network.FriendlyByteBuf;

/** One acknowledgement to the current directory offer. No model bodies travel in this direction. */
public record C2SModelSyncPayload(long exchange, byte[] data) {
    public static final int MAX_REPLY = 1024;

    public C2SModelSyncPayload {
        if (exchange <= 0 || data.length == 0 || data.length > MAX_REPLY) {
            throw new IllegalArgumentException("Invalid directory acknowledgement");
        }
    }

    public static void encode(C2SModelSyncPayload message, FriendlyByteBuf buf) {
        buf.writeLong(message.exchange);
        buf.writeBytes(message.data);
    }

    public static C2SModelSyncPayload decode(FriendlyByteBuf buf) {
        long exchange = buf.readLong();
        if (buf.readableBytes() > MAX_REPLY) throw new IllegalArgumentException("Oversized directory acknowledgement");
        byte[] data = new byte[buf.readableBytes()];
        buf.readBytes(data);
        return new C2SModelSyncPayload(exchange, data);
    }
}
