package org.openysm.showcase.network.message;

import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.util.YSMThreadPool;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.Connection;
import org.openysm.showcase.internal.api.network.PacketContext;

import java.nio.ByteBuffer;
import java.util.UUID;

public class C2SModelSyncPayload {

    private final ByteBuffer data;

    public C2SModelSyncPayload(ByteBuffer data) {
        this.data = data;
    }

    public static void encode(C2SModelSyncPayload message, FriendlyByteBuf buf) {
        buf.writeBytes(message.data.duplicate());
    }

    public static C2SModelSyncPayload decode(FriendlyByteBuf buf) {
        ByteBuffer data = ByteBuffer.allocateDirect(buf.readableBytes());
        buf.readBytes(data);
        return new C2SModelSyncPayload(data);
    }

    public static void handle(C2SModelSyncPayload message, PacketContext ctx) {
        if (ctx.isServerSide() && ctx.getSender() != null) {
            UUID playerId = ctx.getSender().getUUID();
            Connection connection = ctx.getConnection();
            YSMThreadPool.submitSync(() -> ServerModelManager.nativeSendModelData(playerId, connection, message.data));
        }
    }
}
