package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.net.InetSocketAddress;

/** Client-side probe for a normal isolated dedicated server; it installs no server fixture. */
public final class ReleaseProbeClient implements ClientModInitializer {
    private int phase;
    private int preview;
    private long request;
    private int uploadWidth = 2048;
    private boolean selecting;
    private String publishedHash;

    private void checkUpload(String pair) {
        if (uploadWidth > 2049) return;
        String model = ClientModelCatalog.localKey("width" + uploadWidth);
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
        boolean reject = uploadWidth == 2049 && pair.equals("v17-server");
        if (!status.equals(reject ? "compat_legacy_rejected" : "published")) {
            throw new AssertionError("Unexpected upload result for " + model + ": " + status);
        }
        var own = ShowcaseClient.appearance(net.minecraft.client.Minecraft.getInstance().player.getUUID());
        if (own == null || own.kind() != LookProtocol.Kind.CUSTOM || (reject
                ? !own.sha256().equals(publishedHash) : !own.model().equals("width" + uploadWidth))) {
            throw new AssertionError("Wrong publication after " + status + ": " + own);
        }
        selecting = false;
        if (uploadWidth == 2048 && !pair.equals("v17-client")) {
            publishedHash = own.sha256();
            uploadWidth = 2049;
            return;
        }
        if (!reject && uploadWidth == 2049 && own.sha256().equals(publishedHash)) {
            throw new AssertionError("The wide appearance was not published to the current server");
        }
        uploadWidth = 2050;
        Signals.write("compat-pass", pair + ": v17 LOOK assembled; 2048 published; " + switch (pair) {
            case "v17-server" -> "older-server notice confirmed, 2049 rejected locally, previous publication retained";
            case "v17-client" -> "long clip and 2049 descriptors withheld";
            default -> "long clip and 2049 assembled and published without a compatibility notice";
        });
    }

    private void checkSaved(String pair) {
        if (!ShowcaseClient.policy().operator()) return;
        if (preview == 4) {
            checkUpload(pair);
            return;
        }
        if (preview == 0) {
            if (!pair.equals("v17-client")) {
                try {
                    var notice = ShowcaseClient.class.getMethod("compatibilityStatus").invoke(null);
                    if (!notice.equals(pair.equals("v17-server") ? "compat_previous" : ""))
                        throw new AssertionError("Wrong compatibility notice: " + notice);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            if (ShowcaseClient.manage(0) == 0) throw new AssertionError("No roster request");
            preview = 1;
            return;
        }
        var page = ShowcaseClient.manager();
        if (page == null) return;
        int version = preview == 1 ? 17 : preview == 2 ? 19 : 2049;
        if (request == 0) {
            var row = page.rows().stream().filter(r -> r.model().equals("fixture" + version)).findFirst().orElseThrow();
            request = ShowcaseClient.inspect(row.player(), row.revision());
            if (request == 0) throw new AssertionError("Inspection not started");
            return;
        }
        var result = ShowcaseClient.inspection();
        if (result == null || result.requestId() != request) return;
        if (version != 17 && pair.equals("v17-client")) {
            if (result.look() != null || !result.status().equals("incompatible")) throw new AssertionError(result);
        } else {
            if (result.look() == null || !result.look().sha256().equals(Signals.read("hash-" + version)))
                throw new AssertionError(result);
            if (ShowcaseClient.inspectionAssembly() == null) return;
        }
        ShowcaseClient.stopInspection(request);
        request = 0;
        preview = pair.equals("v17-server") ? 4 : preview + 1;
    }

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
            if (phase == 2 && Signals.has("compat-pair")) checkSaved(Signals.read("compat-pair"));
            if (phase == 2 && canStop && Signals.has("permit-stop")) {
                listener.sendCommand("stop");
                phase = 3;
            }
        });
    }
}
