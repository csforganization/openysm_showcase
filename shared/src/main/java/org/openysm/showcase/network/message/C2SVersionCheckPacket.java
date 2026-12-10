package org.openysm.showcase.network.message;

import org.openysm.showcase.network.NetworkHandler;
import net.minecraft.network.FriendlyByteBuf;

public record C2SVersionCheckPacket(String version) {
    public C2SVersionCheckPacket() {
        this(NetworkHandler.VERSION);
    }

    public static C2SVersionCheckPacket decode(FriendlyByteBuf buf) {
        String version = buf.readUtf(16);
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing directory version data");
        return new C2SVersionCheckPacket(version);
    }

    public static void encode(C2SVersionCheckPacket message, FriendlyByteBuf buf) {
        buf.writeUtf(message.version, 16);
    }
}
