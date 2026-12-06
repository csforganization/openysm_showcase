package org.openysm.showcase.network.message;

import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.network.NetworkHandler;
import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.internal.api.network.PacketContext;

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

    public static void handle(S2CVersionCheckPacket message, PacketContext ctx) {
        if (!NetworkHandler.VERSION.equals(message.version)) {
            return;
        }
        if (NetworkHandler.negotiateChannel(ctx.getConnection(), message.version)) {
            ctx.enqueueWork(() -> {
                ClientOnlyMode.leaveStandalone();
                ClientModelManager.onSyncConnected();
            });
        }
        // A server can retry its offer if our previous reply was not received.
        NetworkHandler.sendVersionCheck(ctx.getConnection());
    }
}
