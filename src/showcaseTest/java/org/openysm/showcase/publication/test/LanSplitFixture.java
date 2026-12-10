package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

/** Exercises real Minecraft client / integrated host / TCP guest play without adding a server entrypoint. */
public final class LanSplitFixture implements ClientModInitializer {
    private static final String ALEX = BundledModels.key("misc/1_alex");
    private static final String STEVE = BundledModels.key("misc/2_steve");
    private static final String WORLD = "split-lan-world";
    private int phase;
    private int ticks;

    @Override public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        int port = Integer.getInteger("showcase.test.port");
        var loader = FabricLoader.getInstance();
        boolean serverInstalled = loader.isModLoaded("openysm_showcase_server");
        if (!loader.isModLoaded("openysm_showcase_client") || loader.isModLoaded("openysm_showcase")
                || loader.getAllMods().stream().filter(mod -> mod.getMetadata().getId().equals("openysm_showcase_core")).count() != 1L
                || serverInstalled != role.equals("Publisher")) {
            throw new IllegalStateException("LAN fixture loaded the wrong distribution or duplicate core");
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (Signals.has("stop-" + role)) {
                client.stop();
                return;
            }
            var player = client.player;
            if (!role.equals("Guest")) {
                if (phase == 0 && client.gui.screen() instanceof TitleScreen title) {
                    phase = 1;
                    if (Boolean.getBoolean("showcase.test.createWorld")) {
                        client.createWorldOpenFlows().createFreshLevel(WORLD,
                                new LevelSettings(WORLD, GameType.CREATIVE, LevelSettings.DifficultySettings.DEFAULT,
                                        false, WorldDataConfiguration.DEFAULT), new WorldOptions(20L, false, false),
                                role.equals("Solo") ? WorldPresets::createNormalWorldDimensions : WorldPresets::createTestWorldDimensions,
                                title);
                    } else {
                        client.createWorldOpenFlows().openWorld(WORLD, () -> client.gui.setScreen(title));
                    }
                }
                var integrated = client.getSingleplayerServer();
                if (player == null || integrated == null) return;
                if (phase <= 1) {
                    if (ShowcaseClient.available()) throw new IllegalStateException("Unpublished world received policy");
                    if (!ClientModelManager.getModelAssemblyMap().containsKey(ALEX)) return;
                    if (role.equals("Solo") && !ClientOnlyMode.isActive()) throw new IllegalStateException("Client-only world did not become standalone");
                    ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
                    if (ShowcaseClient.mode() == LookProtocol.Mode.PUBLIC) throw new IllegalStateException("Unpublished world entered public mode");
                    if (role.equals("Solo")) {
                        if (ClientOnlySelection.hasSelection()) phase = 3;
                        else {
                            ClientOnlySelection.save(ALEX, "");
                            ClientModelManager.applyClientOnlySelection();
                            phase = 2;
                        }
                    } else {
                        phase = 4;
                        Signals.write("closed-policy-gate", "pass");
                    }
                }
                if (phase == 2 || phase == 3) {
                    if (!PlayerCapability.get(player).map(cap -> ALEX.equals(cap.getModelId()) && cap.isModelReady()).orElse(false)) return;
                    Signals.write(phase == 2 ? "solo-local-selected" : "solo-local-restored", "pass");
                    phase = 4;
                }
                if (phase == 4 && Signals.has("publish-" + role)) {
                    // The runner uses a private loopback-only network namespace and synthetic profiles.
                    integrated.setUsesAuthentication(false);
                    if (!integrated.publishServer(MinecraftServer.MultiplayerScope.LAN, GameType.CREATIVE, false, port)) {
                        throw new IllegalStateException("Vanilla LAN publish failed");
                    }
                    phase = 5;
                    Signals.write("published-" + role, Integer.toString(port));
                }
                if (role.equals("Solo") && phase == 5) {
                    if (ShowcaseClient.available()) throw new IllegalStateException("Client-only LAN world received policy");
                    if (++ticks >= 60) {
                        Signals.write("solo-no-server-policy", "pass");
                        phase = 6;
                    }
                }
                if (role.equals("Publisher") && phase == 5 && ShowcaseClient.available()) {
                    ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
                    phase = 6;
                    Signals.write("host-policy", "pass");
                }
                if (role.equals("Publisher") && phase == 6) {
                    var appearance = ShowcaseClient.appearance(player.getUUID());
                    if (appearance != null && appearance.mode() == LookProtocol.Mode.PUBLIC) {
                        ShowcaseClient.select(STEVE, "");
                        phase = 7;
                    }
                }
                if (role.equals("Publisher") && phase == 7) {
                    var appearance = ShowcaseClient.appearance(player.getUUID());
                    if (appearance != null && STEVE.equals(appearance.model())) Signals.write("host-applied", "pass");
                    if (Signals.has("unpublish")) {
                        if (!integrated.unpublishServer()) throw new IllegalStateException("Vanilla LAN unpublish failed");
                        phase = 8;
                    }
                }
                if (phase == 8 && !ShowcaseClient.available() && ShowcaseClient.mode() == LookProtocol.Mode.LOCAL) {
                    Signals.write("host-unpublished", "pass");
                    phase = 9;
                }
            } else if (player != null && client.level != null) {
                for (var target : client.level.players()) {
                    if (!target.getGameProfile().name().equals("Publisher")) continue;
                    player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
                    var look = ShowcaseClient.appearance(target.getUUID());
                    if (look == null || !STEVE.equals(look.model()) || WireTap.worldBodySubmissions() == 0) continue;
                    var draw = WireTap.world;
                    if (draw != null && draw.entity() == target && STEVE.equals(draw.model()) && draw.textureMatches()) {
                        Signals.write("guest-rendered-host", "%s %s %.2f".formatted(draw.model(), draw.submittedTexture(), draw.forearmWidth()));
                    }
                }
            }
        });
    }
}
