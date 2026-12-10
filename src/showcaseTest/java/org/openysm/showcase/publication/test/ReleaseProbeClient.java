package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.net.InetSocketAddress;

/** Client-side probe for a normal isolated dedicated server; it installs no server fixture. */
public final class ReleaseProbeClient implements ClientModInitializer {
    private int phase;

    @Override public void onInitializeClient() {
        var loader = FabricLoader.getInstance();
        if (!loader.isModLoaded("openysm_showcase_client") || loader.isModLoaded("openysm_showcase_server")) {
            throw new IllegalStateException("Release probe requires the client package only");
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (Signals.has("quit")) {
                client.stop();
                return;
            }
            var listener = client.getConnection();
            if (listener == null || client.player == null || !ShowcaseClient.available()) return;
            if (!(listener.getConnection().getRemoteAddress() instanceof InetSocketAddress address)
                    || !address.getAddress().isLoopbackAddress() || address.getPort() != 25565) {
                throw new IllegalStateException("Refusing to exercise commands outside the isolated release listener");
            }
            var commands = listener.getCommands().getRoot();
            boolean canSave = commands.getChild("save-all") != null;
            boolean canStop = commands.getChild("stop") != null;
            if (phase == 0 && !canSave && !canStop) {
                Signals.write("joined-non-op", client.player.getUUID().toString());
                phase = 1;
            }
            if (phase == 1 && canSave && canStop && Signals.has("permit-save")) {
                Signals.write("observed-op", client.player.getUUID().toString());
                listener.sendCommand("save-all flush");
                phase = 2;
            }
            if (phase == 2 && canStop && Signals.has("permit-stop")) {
                listener.sendCommand("stop");
                phase = 3;
            }
        });
    }
}
