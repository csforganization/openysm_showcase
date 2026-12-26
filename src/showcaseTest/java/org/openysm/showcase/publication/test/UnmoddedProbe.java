package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

/** This fixture deliberately runs with only Minecraft and Fabric API. */
public final class UnmoddedProbe implements ClientModInitializer {
    private int ticks;

    @Override public void onInitializeClient() {
        var loader = FabricLoader.getInstance();
        if (loader.isModLoaded("openysm_showcase_client") || loader.isModLoaded("openysm_showcase")
                || loader.isModLoaded("openysm_showcase_core") || loader.isModLoaded("openysm_showcase_server")) {
            throw new AssertionError("Unexpected Showcase installation");
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (Signals.has("quit")) {
                client.stop();
                return;
            }
            if (client.getConnection() == null || client.player == null || client.level == null) return;
            if (++ticks == 1) Signals.write("joined", client.player.getUUID().toString());
            if (ticks == 100) Signals.write("checked", "play");
        });
    }
}
