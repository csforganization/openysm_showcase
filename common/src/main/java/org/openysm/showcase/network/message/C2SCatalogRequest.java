package org.openysm.showcase.network.message;

import org.openysm.showcase.model.ServerModelManager;
import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.internal.api.network.PacketContext;

import java.util.UUID;

/** Requests one bounded window of an advertised directory body. */
public record C2SCatalogRequest(long catalog, int request, UUID hash, int offset) {
    public static void encode(C2SCatalogRequest message, FriendlyByteBuf buf) {
        buf.writeLong(message.catalog);
        buf.writeInt(message.request);
        buf.writeUUID(message.hash);
        buf.writeInt(message.offset);
    }

    public static C2SCatalogRequest decode(FriendlyByteBuf buf) {
        var message = new C2SCatalogRequest(buf.readLong(), buf.readInt(), buf.readUUID(), buf.readInt());
        if (message.catalog == 0 || message.request <= 0 || message.offset < 0
                || message.offset >= S2CCatalogPart.MAX_BODY_BYTES || message.offset % S2CCatalogPart.WINDOW_BYTES != 0
                || buf.isReadable()) {
            throw new IllegalArgumentException("Invalid directory body request");
        }
        return message;
    }

    public static void handle(C2SCatalogRequest message, PacketContext ctx) {
        var sender = ctx.getSender();
        if (ctx.isServerSide() && sender != null) {
            ctx.enqueueWork(() -> ServerModelManager.requestDirectoryBody(sender, ctx.getConnection(), message));
        }
    }
}
