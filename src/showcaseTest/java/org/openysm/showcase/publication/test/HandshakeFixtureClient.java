package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;
import org.openysm.showcase.client.ClientModelManager;

/** Checks negotiation through the visible mode selector without depending on model or form internals. */
public final class HandshakeFixtureClient implements ClientModInitializer {
    private ClientPacketListener previous;
    private int connections;
    private int playTicks;

    @Override public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        boolean noService = "unmatched".equals(System.getProperty("showcase.test.stage"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var connection = client.getConnection();
            if (connection == null || client.player == null || client.level == null) return;
            if (previous != connection) {
                previous = connection;
                connections++;
                playTicks = 0;
            }
            if (WireTap.RELOAD_DIRECTORY && Signals.has("directory-released")
                    && ClientModelManager.getSyncStatus().getCurrentState() == ClientModelManager.SyncState.IDLE) {
                checkDirectory();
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
            if (noService && ++playTicks == 100) Signals.write("no-service-" + role, result);
        });
    }

    private void checkDirectory() {
        int replies = WireTap.DIRECTORY_REPLIES.get();
        String model = "reload-fixture";
        if (!Signals.has("directory-applied")) {
            if (ClientModelManager.isDirectoryModelDeferred(model)) {
                Signals.write("directory-applied", connections + " " + replies);
            }
        } else if (!Signals.has("directory-expanded")) {
            var packs = ClientModelManager.getModelPackMap();
            for (int i = 0; i < 3; i++) {
                var pack = packs.get("volume-" + i + "/");
                if (pack == null || !("volume-" + i).equals(pack.getName()) || pack.getDescription() == null
                        || pack.getDescription().length() != 25_000 || !pack.getDescription().endsWith("-" + i)) return;
            }
            if (ClientModelManager.requestDirectoryModel(model)) return;
            if (ClientModelManager.peekLoadedModel(model) != null) {
                Signals.write("directory-expanded", connections + " " + replies + " " + WireTap.DIRECTORY_FRAGMENTS.get());
            }
        } else if (Signals.has("directory-refused") && !Signals.has("directory-retained")) {
            boolean retained = ClientModelManager.peekLoadedModel(model) != null
                    && ClientModelManager.getModelPackMap().containsKey("volume-2/");
            Signals.write("directory-retained", connections + " " + replies + " " + retained);
        } else if (!Signals.has("directory-reduced") && replies == 4
                && !ClientModelManager.getModelAssemblyMap().containsKey(model)
                && ClientModelManager.getModelPackMap().keySet().stream().noneMatch(p -> p.startsWith("volume-"))
                && ClientModelManager.isDirectoryModelDeferred("replacement-fixture")) {
            Signals.write("directory-reduced", connections + " " + replies);
        }
    }
}
