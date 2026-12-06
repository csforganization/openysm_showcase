package org.openysm.showcase.network.message;

import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.publication.server.ShowcaseServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.YSMChannel;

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

    public static void handle(C2SVersionCheckPacket message, PacketContext ctx) {
        ServerPlayer sender = ctx.getSender();
        if (sender != null && YSMChannel.canSendToClientPlayer(sender)
                && NetworkHandler.negotiateChannel(ctx.getConnection(), message.version)) {
            // If the initial S2C probe could not be sent yet, let this client probe complete both sides.
            NetworkHandler.sendServerVersionCheck(sender, false);
            ServerModelManager.validatePlayerModel(sender);
            ModelInfoCapability.get(sender).ifPresent(cap -> {
                boolean wasMandatory = cap.isMandatory();
                cap.setMandatory(false);
                cap.stopAnimation(sender);
                if (wasMandatory) ShowcaseServer.legacyOverrideChanged(sender);
            });
            AuthModelsCapability.get(sender).ifPresent(cap -> {
                NetworkHandler.sendToClientPlayer(new S2CSyncAuthModelsPacket(cap.getAuthModels()), sender);
            });
            StarModelsCapability.get(sender).ifPresent(cap -> {
                NetworkHandler.sendToClientPlayer(new S2CSyncStarModelsPacket(cap.getStarModels()), sender);
            });
            ServerModelManager.requestPlayerAuth(sender, null);
        }
    }
}