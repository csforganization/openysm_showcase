package org.openysm.showcase.network.message;

import org.openysm.showcase.network.NetworkHandler;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.internal.api.network.PacketContext;

public class C2SRequestExecuteMolangPacket {

    private static final int MAX_FORM_CHARS = 8192;

    private final String animationName;

    private final int entityId;

    public C2SRequestExecuteMolangPacket(String str, int i) {
        this.animationName = str;
        this.entityId = i;
    }

    public static void encode(C2SRequestExecuteMolangPacket message, FriendlyByteBuf buf) {
        buf.writeUtf(message.animationName, MAX_FORM_CHARS);
        buf.writeVarInt(message.entityId);
    }

    public static C2SRequestExecuteMolangPacket decode(FriendlyByteBuf buf) {
        return new C2SRequestExecuteMolangPacket(buf.readUtf(MAX_FORM_CHARS), buf.readVarInt());
    }

    public static void handle(C2SRequestExecuteMolangPacket message, PacketContext ctx) {
        // Only the in-process host authors directory commands through this route.
        if (ctx.isServerSide() && ctx.getConnection().isMemoryConnection()) {
            ctx.enqueueWork(() -> handleOnServer(message, ctx.getSender()));
        }
    }

    private static void handleOnServer(C2SRequestExecuteMolangPacket message, ServerPlayer sender) {
        Entity entity;
        if (sender == null || !sender.isAlive() || (entity = sender.level().getEntity(message.entityId)) == null) {
            return;
        }
        NetworkHandler.sendToTrackingEntity(new S2CExecuteMolangPacket(message.entityId, message.animationName), entity);
    }
}