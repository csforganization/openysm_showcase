package org.openysm.showcase.publication;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** Wire codec registration shared by the client and server entrypoints. */
public final class LookPayloadRegistration {
    private LookPayloadRegistration() {}

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(LookProtocol.ToServer.TYPE, LookProtocol.ToServer.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LookProtocol.ToClient.TYPE, LookProtocol.ToClient.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LookProtocol.BotTarget.TYPE, LookProtocol.BotTarget.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LookProtocol.BotPolicy.TYPE, LookProtocol.BotPolicy.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(LookProtocol.BotSettings.TYPE, LookProtocol.BotSettings.CODEC);
    }
}
