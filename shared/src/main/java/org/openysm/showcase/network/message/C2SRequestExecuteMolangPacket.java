package org.openysm.showcase.network.message;

import net.minecraft.network.FriendlyByteBuf;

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

    String animationName() {
        return animationName;
    }

    int entityId() {
        return entityId;
    }
}
