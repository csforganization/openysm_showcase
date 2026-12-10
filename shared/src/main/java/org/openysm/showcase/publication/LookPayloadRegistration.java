package org.openysm.showcase.publication;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** Wire codec registration shared by the client and server entrypoints. */
public final class LookPayloadRegistration {
    private LookPayloadRegistration() {}

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(LookProtocol.ToServer.TYPE, LookProtocol.ToServer.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LookProtocol.ToClient.TYPE, LookProtocol.ToClient.CODEC);
    }
}
