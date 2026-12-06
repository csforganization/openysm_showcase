package org.openysm.showcase.network.message;

import org.openysm.showcase.client.ClientModelManager;
import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.internal.api.network.PacketContext;

import java.util.UUID;

/** Carries bytes from the existing encrypted directory cache. */
public record S2CCatalogPart(long catalog, int request, UUID hash, int total, int offset, byte[] bytes) {
    public static final int PART_BYTES = 30_720;
    public static final int WINDOW_BYTES = PART_BYTES * 16;
    public static final int MAX_BODY_BYTES = 64 * 1024 * 1024;

    public static void encode(S2CCatalogPart message, FriendlyByteBuf buf) {
        buf.writeLong(message.catalog);
        buf.writeInt(message.request);
        buf.writeUUID(message.hash);
        buf.writeInt(message.total);
        buf.writeInt(message.offset);
        buf.writeBytes(message.bytes);
    }

    public static S2CCatalogPart decode(FriendlyByteBuf buf) {
        long catalog = buf.readLong();
        int request = buf.readInt();
        UUID hash = buf.readUUID();
        int total = buf.readInt();
        int offset = buf.readInt();
        int length = buf.readableBytes();
        boolean unavailable = total == 0 && offset == 0 && length == 0;
        boolean part = total > 0 && total <= MAX_BODY_BYTES && offset >= 0 && offset < total
                && offset % PART_BYTES == 0 && length == Math.min(PART_BYTES, total - offset);
        if (catalog == 0 || request <= 0 || (!unavailable && !part)) {
            throw new IllegalArgumentException("Invalid directory body part");
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        return new S2CCatalogPart(catalog, request, hash, total, offset, bytes);
    }

    public static void handle(S2CCatalogPart message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> ClientModelManager.receiveDirectoryPart(ctx.getConnection(), message));
        }
    }
}
