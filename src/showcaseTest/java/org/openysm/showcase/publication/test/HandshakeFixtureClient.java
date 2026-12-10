package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;

/** Checks negotiation through the visible mode selector without depending on model or form internals. */
public final class HandshakeFixtureClient implements ClientModInitializer {
    private ClientPacketListener previous;
    private int connections;

    @Override public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var connection = client.getConnection();
            if (connection == null || client.player == null || client.level == null) return;
            if (previous != connection) {
                previous = connection;
                connections++;
            }
            if (!(client.gui.screen() instanceof ShowcaseModeScreen)) client.gui.setScreen(new ShowcaseModeScreen(null));
            var button = client.gui.screen().children().stream().filter(AbstractWidget.class::isInstance)
                    .map(AbstractWidget.class::cast)
                    .filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents title
                            && title.getKey().equals("gui.openysm_showcase.showcase.mode.public"))
                    .findFirst().orElseThrow();
            String status = ShowcaseClient.connectionStatus();
            String result = (status.isEmpty() ? "ready" : status) + " " + WireTap.HELLOS.get()
                    + " " + button.active + " " + connections;
            if (!result.equals(Signals.read("handshake-" + role))) Signals.write("handshake-" + role, result);
        });
    }
}
