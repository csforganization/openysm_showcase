package org.openysm.showcase.network.message;

import org.openysm.showcase.network.NetworkHandler;
import net.minecraft.network.FriendlyByteBuf;

public record S2CVersionCheckPacket(String version) {
    public S2CVersionCheckPacket() {
        this(NetworkHandler.VERSION);
    }

    public static S2CVersionCheckPacket decode(FriendlyByteBuf buf) {
        String version = buf.readUtf(16);
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing directory version data");
        return new S2CVersionCheckPacket(version);
    }

    public static void encode(S2CVersionCheckPacket message, FriendlyByteBuf buf) {
        buf.writeUtf(message.version, 16);
    }
}
