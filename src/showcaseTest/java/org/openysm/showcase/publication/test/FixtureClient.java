package org.openysm.showcase.publication.test;

import org.openysm.showcase.NativeLibLoader;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

/** Records the real client reaching Fabric's PLAY state. */
public final class FixtureClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            Signals.write("renderer-" + role, NativeLibLoader.isLoaded() ? "native" : "fallback");
            Signals.write("joined-" + role, handler.getConnection().getRemoteAddress().toString());
        });
    }
}
