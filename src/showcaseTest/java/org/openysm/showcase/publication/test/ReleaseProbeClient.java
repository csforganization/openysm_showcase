package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.net.InetSocketAddress;

/** Client-side probe for a normal isolated dedicated server; it installs no server fixture. */
public final class ReleaseProbeClient implements ClientModInitializer {
    private static final String[] SAVED = {"short", "long", "dense", "wide"};
    private int phase;
    private int preview;
    private long request;
    private int uploadWidth = 2048;
    private boolean denseUpload;
    private boolean finished;
    private boolean selecting;
    private String publishedHash;

    private void checkUpload(String pair) {
        if (finished) return;
        String label = denseUpload ? "dense" : "width" + uploadWidth;
        String model = ClientModelCatalog.localKey(label);
        if (!ClientModelManager.hasLocalShowcaseSource(model)) return;
        if (ShowcaseClient.mode() != LookProtocol.Mode.PUBLIC) {
            ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
            return;
        }
        if (!selecting) {
            if (ShowcaseClient.status().equals("waiting")) return;
            ShowcaseClient.select(model, "surface");
            selecting = true;
            return;
        }
        String status = ShowcaseClient.status();
        if (status.isEmpty() || java.util.Set.of("waiting", "packing", "uploading", "validating").contains(status)) return;
        if (!status.equals("published")) {
            throw new AssertionError("Unexpected upload result for " + model + ": " + status);
        }
        var own = ShowcaseClient.appearance(net.minecraft.client.Minecraft.getInstance().player.getUUID());
        if (own == null || own.kind() != LookProtocol.Kind.CUSTOM || !own.model().equals(label)
                || own.sha256().equals(publishedHash)) {
            throw new AssertionError("Wrong publication after " + status + ": " + own);
        }
        selecting = false;
        publishedHash = own.sha256();
        if (uploadWidth == 2048) {
            uploadWidth = 2049;
        } else if (!denseUpload) {
            denseUpload = true;
        } else {
            finished = true;
            Signals.write("compat-pass", pair + " LOOK v5 short, long, dense and wide assembled. "
                    + "Published 2048, 2049 and 530000-key models.");
        }
    }

    private void checkSaved(String pair) {
        if (!ShowcaseClient.policy().operator()) return;
        if (preview > SAVED.length) {
            checkUpload(pair);
            return;
        }
        if (preview == 0) {
            if (LookProtocol.VERSION != 21 || !ClientPlayNetworking.canSend(LookProtocol.ToServer.TYPE)
                    || !ShowcaseClient.connectionStatus().isEmpty()) {
                throw new AssertionError("Missing current appearance channel or policy");
            }
            if (ShowcaseClient.manage(0) == 0) throw new AssertionError("No roster request");
            preview = 1;
            return;
        }
        var page = ShowcaseClient.manager();
        if (page == null) return;
        String fixture = SAVED[preview - 1];
        if (request == 0) {
            var row = page.rows().stream().filter(r -> r.model().equals("fixture" + fixture)).findFirst().orElseThrow();
            request = ShowcaseClient.inspect(row.player(), row.revision());
            if (request == 0) throw new AssertionError("Inspection not started");
            return;
        }
        var result = ShowcaseClient.inspection();
        if (result == null || result.requestId() != request) return;
        if (result.look() == null || !result.look().sha256().equals(Signals.read("hash-" + fixture)))
            throw new AssertionError(result);
        if (ShowcaseClient.inspectionAssembly() == null) return;
        ShowcaseClient.stopInspection(request);
        request = 0;
        preview++;
    }

    @Override public void onInitializeClient() {
        var loader = FabricLoader.getInstance();
        if (!loader.isModLoaded("openysm_showcase_client") || loader.isModLoaded("openysm_showcase_server")) {
            throw new IllegalStateException("Release probe requires the client package only");
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // A slow frame can still have catch-up ticks after stop(). Do not run mod shutdown hooks again.
            if (!client.isRunning()) return;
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
            if (phase == 2 && Signals.has("compat-pair")) checkSaved(Signals.read("compat-pair"));
            if (phase == 2 && canStop && Signals.has("permit-stop")) {
                listener.sendCommand("stop");
                phase = 3;
            }
        });
    }
}
