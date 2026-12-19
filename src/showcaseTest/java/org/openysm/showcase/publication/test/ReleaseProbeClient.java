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
    private boolean denseUpload;
    private boolean finished;
    private boolean selecting;
    private String publishedHash;

    private void checkUpload(String pair) {
        if (finished) return;
        int[] dialects = compatibilityPair(pair);
        int clientDialect = dialects[0], serverDialect = dialects[1];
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
        boolean reject = denseUpload ? serverDialect < 20 : uploadWidth == 2049 && serverDialect == 17;
        if (!status.equals(reject ? "compat_legacy_rejected" : "published")) {
            throw new AssertionError("Unexpected upload result for " + model + ": " + status);
        }
        var own = ShowcaseClient.appearance(net.minecraft.client.Minecraft.getInstance().player.getUUID());
        if (own == null || own.kind() != LookProtocol.Kind.CUSTOM || (reject
                ? !own.sha256().equals(publishedHash) : !own.model().equals(label))) {
            throw new AssertionError("Wrong publication after " + status + ": " + own);
        }
        selecting = false;
        if (uploadWidth == 2048 && clientDialect != 17) {
            publishedHash = own.sha256();
            uploadWidth = 2049;
            return;
        }
        if (!reject && uploadWidth == 2049 && own.sha256().equals(publishedHash)) {
            throw new AssertionError("The wide appearance was not published to the current server");
        }
        if (!denseUpload && uploadWidth == 2049 && clientDialect == 20) {
            publishedHash = own.sha256();
            denseUpload = true;
            return;
        }
        finished = true;
        Signals.write("compat-pass", pair + ": v17 LOOK assembled; 2048 published; "
                + (clientDialect == 17 ? "legacy client" : serverDialect == 17 ? "2049 rejected before upload" : "2049 published")
                + (denseUpload ? reject ? "; dense rejected locally" : "; dense published" : "")
                + (serverDialect == 20 ? clientDialect == 20 ? "; dense assembled" : "; dense withheld" : ""));
    }

    private void checkSaved(String pair) {
        if (!ShowcaseClient.policy().operator()) return;
        int[] dialects = compatibilityPair(pair);
        if (preview == 5) {
            checkUpload(pair);
            return;
        }
        if (preview == 0) {
            if (LookProtocol.VERSION != dialects[0]) throw new AssertionError("Unexpected client protocol " + LookProtocol.VERSION);
            if (dialects[0] == 17) {
                try {
                    ShowcaseClient.class.getMethod("compatibilityStatus");
                    throw new AssertionError("The v17 client unexpectedly exposes the newer compatibility interface");
                } catch (NoSuchMethodException expected) { /* The fixed-floor client has no such API. */ }
            } else {
                String expected = dialects[0] > dialects[1] ? "compat_previous"
                        : dialects[0] < dialects[1] ? "compat_newer" : "";
                try {
                    var current = ShowcaseClient.class.getDeclaredField("current");
                    current.setAccessible(true);
                    Object session = current.get(null);
                    var selected = session.getClass().getDeclaredField("dialect");
                    selected.setAccessible(true);
                    Object dialect = selected.get(session);
                    int version = (int) dialect.getClass().getMethod("version").invoke(dialect);
                    if (version != Math.min(dialects[0], dialects[1])) throw new AssertionError("Wrong channel: " + version);
                    var notice = ShowcaseClient.class.getMethod("compatibilityStatus").invoke(null);
                    if (!notice.equals(expected)) throw new AssertionError("Wrong compatibility notice: " + notice + ", expected " + expected);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            if (ShowcaseClient.manage(0) == 0) throw new AssertionError("No roster request");
            preview = 1;
            return;
        }
        var page = ShowcaseClient.manager();
        if (page == null) return;
        int version = preview == 1 ? 17 : preview == 2 ? 19 : preview == 3 ? 20 : 2049;
        if (request == 0) {
            var row = page.rows().stream().filter(r -> r.model().equals("fixture" + version)).findFirst().orElseThrow();
            request = ShowcaseClient.inspect(row.player(), row.revision());
            if (request == 0) throw new AssertionError("Inspection not started");
            return;
        }
        var result = ShowcaseClient.inspection();
        if (result == null || result.requestId() != request) return;
        boolean incompatible = version == 2049 ? dialects[0] < 19 : dialects[0] < version;
        if (incompatible) {
            if (result.look() != null || !result.status().equals("incompatible")) throw new AssertionError(result);
        } else {
            if (result.look() == null || !result.look().sha256().equals(Signals.read("hash-" + version)))
                throw new AssertionError(result);
            if (ShowcaseClient.inspectionAssembly() == null) return;
        }
        ShowcaseClient.stopInspection(request);
        request = 0;
        if (preview == 1) preview = dialects[1] == 17 ? 5 : 2;
        else if (preview == 2) preview = dialects[1] == 20 ? 3 : 4;
        else preview++;
    }

    private static int[] compatibilityPair(String pair) {
        if (pair.startsWith("c") && pair.contains("-s")) {
            String[] parts = pair.substring(1).split("-s", 2);
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        }
        return switch (pair) {
            case "v17-server" -> new int[]{19, 17};
            case "v17-client" -> new int[]{17, 19};
            case "current" -> new int[]{LookProtocol.VERSION, LookProtocol.VERSION};
            default -> throw new IllegalArgumentException("Unknown compatibility pair: " + pair);
        };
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
