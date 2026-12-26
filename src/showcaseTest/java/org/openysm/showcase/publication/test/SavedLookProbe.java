package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.util.Map;

/** Only the first session publishes a model. All later sessions must restore the saved choice. */
public final class SavedLookProbe implements ClientModInitializer {
    private static final String MODEL = "showcase-fixture";
    private static final String LOCAL = ClientModelCatalog.localKey(MODEL);
    private final String role = System.getProperty("showcase.test.role");
    private String stage = System.getProperty("showcase.test.stage");
    private ServerData reconnect;
    private int ticks;
    private int phase;
    private boolean changed;
    private boolean joined;
    private long inspection;

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (Signals.has("quit")) {
                client.stop();
                return;
            }
            if (reconnect != null) {
                rejoinWhenReady(client);
                return;
            }
            if (joined && Signals.has("disconnect")) {
                reconnect = java.util.Objects.requireNonNull(client.getCurrentServer());
                client.disconnect(new TitleScreen(), false);
                return;
            }
            if (!joined && client.gui.screen() instanceof DisconnectedScreen) {
                if (!Signals.has("join-failed")) Signals.write("join-failed", stage);
                return;
            }
            var player = client.player;
            if (player == null || client.level == null || client.getConnection() == null) return;
            if (!joined) {
                Signals.write("joined", player.getUUID().toString());
                joined = true;
            }
            ticks++;
            if (!stage.equals("seed") && (WireTap.OFFERS.get() != 0 || WireTap.UP_BYTES.get() != 0 || WireTap.PACK_CALLS.get() != 0)) {
                throw new AssertionError("A returning player unexpectedly attempted a new upload");
            }
            if (stage.equals("unmatched") || stage.equals("isolated")) {
                if (WireTap.RESTORES.get() != 0 || WireTap.PUBLIC_SELECTS.get() != 0) {
                    throw new AssertionError("A previous world selection leaked into another connection");
                }
                if (stage.equals("unmatched")) {
                    if (ShowcaseClient.available() || YSMChannelClientImpl.isClientConnected() || WireTap.HELLOS.get() != 0) throw new AssertionError("Unexpected handshake");
                } else {
                    if (!ShowcaseClient.available()) return;
                    if (ShowcaseClient.policy().serverScope().toString().equals(Signals.read("old-scope"))
                            || ShowcaseClient.mode() == LookProtocol.Mode.PUBLIC) throw new AssertionError("Wrong server preference");
                }
                if (ticks >= 100 && phase == 0) {
                    Signals.write("checked", stage);
                    phase = 1;
                }
                return;
            }
            if (ticks % 300 == 0) {
                var self = PlayerCapability.get(player).orElseThrow();
                System.out.println("Saved look probe " + stage + " phase=" + phase + " mode=" + ShowcaseClient.mode()
                        + " directory=" + YSMChannelClientImpl.isClientConnected() + " status=" + ShowcaseClient.status()
                        + " model=" + ClientModelCatalog.displayPath(self.getModelId()) + " ready=" + self.isModelReady() + " drew=" + WireTap.worldBodySubmissions());
            }
            if (!ShowcaseClient.available() || !YSMChannelClientImpl.isClientConnected() || ShowcaseClient.isRestoringAppearance()) return;
            if (stage.equals("inspect")) {
                inspectOffline();
                return;
            }
            if (ShowcaseClient.policy().operator()) throw new AssertionError("Test players must be ordinary users");
            boolean owner = role.equals("Publisher");
            if (stage.equals("damaged")) {
                var look = ShowcaseClient.appearance(player.getUUID());
                if (look != null && look.kind() == LookProtocol.Kind.DEFAULT && WireTap.RESTORES.get() > 0
                        && ShowcaseClient.status().equals("restore_unavailable") && !Signals.has("checked")) {
                    Signals.write("checked", "restoration refused");
                }
                return;
            }
            if (role.equals("ViewerA") && phase == 0) {
                if (stage.equals("seed")) ShowcaseClient.setMode(LookProtocol.Mode.VANILLA);
                if (ShowcaseClient.mode() != LookProtocol.Mode.VANILLA || ShowcaseClient.inheritsDefaultMode()) return;
                phase = 1;
                Signals.write("vanilla", "explicit");
            }
            if (owner && stage.equals("seed")) publish(player);
            if (stage.equals("seed")) {
                for (Player target : client.level.players()) {
                    if (target.getGameProfile().name().equals("ViewerA")) observeVehicle(target);
                }
            }
            for (Player target : client.level.players()) {
                if (!WireTap.isPublisher(target.getUUID())) continue;
                if (!owner) player.lookAt(EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
                var look = ShowcaseClient.appearance(target.getUUID());
                if (look == null || look.kind() != LookProtocol.Kind.CUSTOM || !MODEL.equals(look.model())
                        || !"winter".equals(look.values().get("v.season"))) return;
                String texture = Signals.read("expected");
                if (owner && !changed && Signals.has("change")) {
                    ShowcaseClient.texture(PlayerCapability.get(player).orElseThrow().getModelId(), "surface");
                    changed = true;
                    return;
                }
                if (!texture.equals(look.texture()) || Signals.has(texture)) return;
                String binding = "drawn";
                if (owner) {
                    // A folder importer revision can change the local model fingerprint even
                    // when the source files are unchanged. Only an exact match may bind locally.
                    String currentSource = ClientModelManager.localShowcaseSourceHash(LOCAL);
                    if (currentSource == null && !stage.equals("missing-source")) return;
                    boolean local = stage.equals("seed") || Signals.read("approved-source").equals(currentSource);
                    var cap = PlayerCapability.get(player).orElseThrow();
                    if (ShowcaseClient.mode() != LookProtocol.Mode.PUBLIC || !cap.isModelReady()
                            || !texture.equals(cap.getCurrentTextureName())) return;
                    if (local ? !LOCAL.equals(cap.getModelId())
                            : !cap.hasTransientModel() || !("showcase:" + look.sha256()).equals(cap.getModelId())) return;
                    binding = local ? "matching-source" : "approved-body";
                    if (stage.equals("seed") ? WireTap.UP_BYTES.get() == 0 : WireTap.RESTORES.get() == 0) {
                        throw new AssertionError("Missing initial upload or subsequent automatic restore");
                    }
                } else {
                    var draw = WireTap.world;
                    if (draw == null || draw.entity() != target || !draw.textureMatches() || !texture.equals(draw.texture())
                            || !("showcase:" + look.sha256()).equals(draw.model())) return;
                }
                Signals.write(texture, ShowcaseClient.policy().serverScope() + " " + look.sha256() + " "
                        + WireTap.UP_BYTES.get() + " " + WireTap.DOWN_BYTES.get() + " " + WireTap.RESTORES.get() + " " + binding);
            }
        });
    }

    private static void observeVehicle(Player rider) {
        var cart = rider.getVehicle();
        if (cart == null || cart.getType() != EntityTypes.MINECART || Signals.has("cart-cleared")) return;
        var state = VehicleCapability.get(cart).orElseThrow();
        if (!Signals.has("cart-bound")) {
            if (state.isModelInitialized() && BundledModels.key("misc/1_alex").equals(state.getModelId())) {
                Signals.write("cart-bound", cart.getUUID().toString());
            }
        } else if (!state.isModelInitialized() && "default".equals(state.getModelId())) {
            if (!Signals.read("cart-bound").equals(cart.getUUID().toString())) throw new AssertionError("Rider changed carts");
            Signals.write("cart-cleared", cart.getUUID().toString());
        }
    }

    private void rejoinWhenReady(Minecraft client) {
        if (client.level != null || client.getConnection() != null) return;
        if (!Signals.has("disconnected")) Signals.write("disconnected", stage);
        String next = Signals.read("rejoin");
        if (next.isEmpty()) return;
        // Only probe observations are per-connection. Keep the actual mod, its caches and
        // the lifetime counters for forbidden uploads intact throughout the reconnect.
        stage = next;
        System.setProperty("showcase.test.stage", stage);
        joined = changed = false;
        ticks = phase = 0;
        WireTap.RESTORES.set(0);
        WireTap.PUBLIC_SELECTS.set(0);
        WireTap.DOWN_BYTES.set(0);
        ServerData target = reconnect;
        reconnect = null;
        ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(target.ip), target, false, null);
    }

    private void inspectOffline() {
        if (!ShowcaseClient.policy().operator() || Signals.has("inspected")) return;
        if (phase == 0) {
            if (ShowcaseClient.manage(0) == 0) throw new AssertionError("Missing roster request");
            phase = 1;
            return;
        }
        var page = ShowcaseClient.manager();
        if (page == null) return;
        if (inspection == 0) {
            var row = page.rows().stream().filter(item -> WireTap.isPublisher(item.player())).findFirst().orElseThrow();
            if (row.online() || !MODEL.equals(row.model())) throw new AssertionError("Expected offline owner of saved LOOK");
            inspection = ShowcaseClient.inspect(row.player(), row.revision());
            if (inspection == 0) throw new AssertionError("Could not inspect offline publisher");
            return;
        }
        var reply = ShowcaseClient.inspection();
        if (reply == null || reply.requestId() != inspection) return;
        var look = reply.look();
        if (look == null || !WireTap.isPublisher(look.player()) || !MODEL.equals(look.model())
                || look.kind() != LookProtocol.Kind.CUSTOM) throw new AssertionError("Unexpected inspection reply " + reply);
        if (ShowcaseClient.inspectionAssembly() == null) return;
        ShowcaseClient.stopInspection(inspection);
        Signals.write("inspected", ShowcaseClient.policy().serverScope() + " " + look.sha256() + " "
                + look.texture() + " " + WireTap.DOWN_BYTES.get());
    }

    private void publish(Player player) {
        if (phase == 0 && ClientModelManager.hasLocalShowcaseSource(LOCAL)) {
            ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
            phase = 1;
        } else if (phase == 1 && ShowcaseClient.mode() == LookProtocol.Mode.PUBLIC && !ShowcaseClient.status().equals("waiting")) {
            ShowcaseClient.select(LOCAL, "accent");
            phase = 2;
        } else if (phase == 2 && ticks % 10 == 0) {
            var look = ShowcaseClient.appearance(player.getUUID());
            if (look != null && look.kind() == LookProtocol.Kind.CUSTOM && look.texture().equals("accent")
                    && PlayerCapability.get(player).map(cap -> cap.isModelReady() && LOCAL.equals(cap.getModelId())).orElse(false)) {
                ShowcaseClient.sendValues(Map.of("v.season", "winter"), true);
                phase = 3;
            }
        }
    }
}
