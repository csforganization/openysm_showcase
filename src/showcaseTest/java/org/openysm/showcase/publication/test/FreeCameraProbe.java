package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.util.CameraUtil;

/** Runs only in the isolated CFS release smoke. Test the installed mod's actual toggle callback. */
public final class FreeCameraProbe implements ClientModInitializer {
    private static final String MODEL = BundledModels.key("misc/2_steve");
    private static int bodies;
    private static int temporarySpectatorBodies;
    private static boolean detached;
    private int phase;
    private int spectatorTicks;
    private boolean selected;
    private boolean done;

    public static void observeBody(PlayerCapability model) {
        var client = Minecraft.getInstance();
        if (!detached || ModelPreviewRenderer.isPreview() || model.getEntity() != client.player
                || !MODEL.equals(model.getModelId()) || !model.isModelReady()) return;
        require(client.player.gameMode() != GameType.SPECTATOR, "A real spectator submitted the Showcase body");
        var context = new AnimationContext<Entity>(client.player, model, null, null);
        require(CameraUtil.getCameraType(context) == CameraType.THIRD_PERSON_BACK.ordinal()
                && !CameraUtil.isFirstPerson(model) && !CameraUtil.isBodySpectator(client.player),
                "Detached body was treated as first-person or as a real spectator");
        if (client.player.isSpectator()) temporarySpectatorBodies++;
        bodies++;
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (done || !Signals.has("observed-op") || client.player == null || client.level == null) return;
            if (!selected) {
                ShowcaseClient.setMode(LookProtocol.Mode.LOCAL);
                require(ShowcaseClient.select(MODEL, ""), "Could not select bundled Showcase model");
                selected = true;
            }
            if (client.gameRenderer.mainCamera().isInitialized()) tick(client);
        });
    }

    private void tick(Minecraft client) {
        switch (phase) {
            case 0 -> {
                require(client.options.getCameraType() == CameraType.FIRST_PERSON
                        && CameraUtil.isLocalFirstPerson(client), "Expected attached first person before toggling");
                toggle(true);
                var camera = client.getCameraEntity();
                require(camera != null && camera != client.player && camera.getId() == client.player.getId(),
                        "Tweakeroo did not replace the camera with its same-ID stand-in");
                // Put the camera five blocks south and face the real player's body.
                camera.snapTo(client.player.getX(), client.player.getY(), client.player.getZ() + 5, 180, 0);
                detached = true;
                phase = 1;
            }
            case 1 -> {
                require(client.options.getCameraType() == CameraType.FIRST_PERSON
                        && !CameraUtil.isLocalFirstPerson(client), "Free camera must not be classified by its F5 setting");
                if (temporarySpectatorBodies < 5) return;
                client.player.connection.sendCommand("gamemode spectator");
                phase = 2;
            }
            case 2 -> {
                if (client.player.gameMode() != GameType.SPECTATOR) return;
                require(CameraUtil.isBodySpectator(client.player), "Real spectator must remain a spectator with free camera enabled");
                if (++spectatorTicks < 12) return;
                toggle(false);
                detached = false;
                client.player.connection.sendCommand("gamemode survival");
                phase = 3;
            }
            case 3 -> {
                if (client.player.gameMode() != GameType.SURVIVAL || client.gameRenderer.mainCamera().isDetached()) return;
                require(client.getCameraEntity() == client.player && CameraUtil.isLocalFirstPerson(client),
                        "First person did not resume after disabling free camera");
                client.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
                phase = 4;
            }
            case 4 -> {
                require(!CameraUtil.isLocalFirstPerson(client), "Vanilla F5 third person was treated as first-person");
                client.options.setCameraType(CameraType.FIRST_PERSON);
                phase = 5;
            }
            case 5 -> {
                if (client.gameRenderer.mainCamera().isDetached()) return;
                require(CameraUtil.isLocalFirstPerson(client), "Returning from vanilla F5 did not restore first person");
                Signals.write("free-camera-report", "Tweakeroo toggle: attached first person -> detached same-ID stand-in, F5 unchanged.\n"
                        + "Showcase body submissions while detached: " + bodies + " (" + temporarySpectatorBodies
                        + " with Tweakeroo's temporary spectator flag). True spectator submitted no Showcase body.\n"
                        + "Turning free camera off restored first person; vanilla F5 third person and return also passed.\n");
                done = true;
            }
            default -> throw new IllegalStateException("Unknown probe phase");
        }
    }

    private static void toggle(boolean enabled) {
        try {
            var feature = Class.forName("fi.dy.masa.tweakeroo.config.FeatureToggle");
            feature.getMethod("setBooleanValue", boolean.class).invoke(feature.getField("TWEAK_FREE_CAMERA").get(null), enabled);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot drive the test instance's Tweakeroo toggle", e);
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
