package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.EntityHitResult;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.internal.gui.ModernAnimationRouletteScreen;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.CarpetTargets;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.openysm.showcase.publication.test.mixin.MaidKeyboardInvoker;
import org.openysm.showcase.publication.test.mixin.MaidPickingInvoker;

import static org.lwjgl.glfw.GLFW.*;

/** No Carpet, GCA or TLM installed on the client; exercise the actual modded server over TCP. */
public final class CarpetProbe implements ClientModInitializer {
    private static RemotePlayer outlined;
    private int phase, wheelTicks, deniedTicks;
    private long request;
    private ShowcaseMaidClient.Target target;
    private ShowcaseMaidClient.Target neighbor;
    private final CarpetAudience audience = new CarpetAudience();
    private final CarpetDefaults defaults = new CarpetDefaults();

    public static void drawn(RemotePlayer bot, int outline) {
        if (outline == 0xFFFFCC55) outlined = bot;
        CarpetAudience.drawn(bot);
    }

    public static void nativeFrame(RemotePlayer bot) {
        if (CarpetAudience.replacing && bot.getGameProfile().name().equals("ProbeBot")) CarpetAudience.nativeFrames++;
    }

    @Override public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        if (client.level == null || client.player == null || client.gameMode == null || !Signals.has("joined-non-op")) return;
        if (Signals.has("identity-client")) return;
        var bot = client.level.players().stream().filter(player -> player.getGameProfile().name().equals("ProbeBot"))
                .filter(RemotePlayer.class::isInstance).map(RemotePlayer.class::cast).findFirst().orElse(null);
        if (Signals.has("observe")) {
            audience.observe(client, bot);
            return;
        }
        if (Signals.has("bot-pass")) {
            if (Signals.has("swap-identity")) audience.swap(client, bot);
            return;
        }
        if (phase == 18 && bot == null) {
            check(!CarpetTargets.isBot(outlined) && !target.active(), "Out-of-range bot retained its binding");
            client.player.connection.sendCommand("tp ProbeBot ~ ~ ~2");
            Signals.write("bot-phase", Integer.toString(++phase));
            return;
        }
        if (bot == null || !CarpetTargets.isBot(bot)) return;
        var side = client.level.players().stream().filter(player -> player.getGameProfile().name().equals("ProbeSide"))
                .filter(RemotePlayer.class::isInstance).map(RemotePlayer.class::cast).findFirst().orElse(null);
        if (side == null || !CarpetTargets.isBot(side)) return;
        var screen = client.gui.screen();
        var connection = client.player.connection;
        switch (phase) {
            case 0 -> {
                check(!CarpetTargets.isBot(client.player) && !ShowcaseMaidClient.canEdit(bot), "Non-OP allowed or real user targeted");
                Signals.write("bot-protected", bot.getUUID().toString());
                Signals.write("bot-neighbor", side.getUUID().toString());
            }
            case 1 -> {
                if (!Signals.has("observed-op") || !ShowcaseMaidClient.canEdit(bot) || !ShowcaseMaidClient.canEdit(side) || screen != null) return;
                client.player.lookAt(EntityAnchorArgument.Anchor.EYES, client.player.position().add(0, 1, -5));
                connection.sendCommand("player ProbeBot skin");
            }
            case 2 -> {
                if (!(screen instanceof MaidModelScreen)) return;
                target = pickerTarget(screen, bot);
                check(target.isBot() && target.canShare() && target.mode() == Mode.PUBLIC && target.inheritsDefaultMode(), "Wrong picker binding");
                screen.onClose();
            }
            case 3 -> {
                aim(client, bot);
                if (!defaults.exercise(bot, side, target)) return;
                client.player.lookAt(EntityAnchorArgument.Anchor.EYES, client.player.position().add(0, 1, -5));
                String source = ClientModelCatalog.localKey("probe-body");
                String hash = ClientModelManager.localShowcaseSourceHash(source);
                if (hash == null) return;
                request = target.selectModel(source, "surface", hash);
            }
            case 4 -> {
                if (ShowcaseMaidClient.pending(request)) return;
                check(ShowcaseMaidClient.status(request).equals("published"), ShowcaseMaidClient.status(request));
                connection.sendCommand("player ProbeBot action");
            }
            case 5 -> {
                if (wheelTicks == 0 && !wheel(screen, bot)) return;
                check(wheel(screen, bot), "Off-camera wheel closed early");
                if (++wheelTicks < 60) return;
                screen.onClose();
                target.play("extra2");
            }
            case 6 -> {
                if (!ShowcaseMaidClient.playback(bot).action().equals("extra2")) return;
                if (!target.locked()) {
                    if (wheelTicks == 60) { target.toggleLock(); wheelTicks++; }
                    return;
                }
                if (screen != null) return;
                if (!client.mouseHandler.isMouseGrabbed()) {
                    // Closing a second window in Xvfb may not return mouse focus to the owner.
                    glfwFocusWindow(client.getWindow().handle());
                    client.mouseHandler.grabMouse();
                    return;
                }
                aim(client, bot);
                key(client, GLFW_KEY_LEFT_SHIFT, GLFW_PRESS);
            }
            case 7 -> {
                aim(client, bot);
                if (outlined != bot || !CarpetTargets.shouldOutline(bot)) return;
                key(client, GLFW_KEY_Z, GLFW_PRESS);
                key(client, GLFW_KEY_Z, GLFW_RELEASE);
                key(client, GLFW_KEY_LEFT_SHIFT, GLFW_RELEASE);
                check(wheel(client.gui.screen(), bot), "Z did not open the bot wheel");
                if (!Signals.has("test-gca")) {
                    phase = 11; // Skip the optional inventory flow, keep the Z wheel open.
                    Signals.write("bot-phase", Integer.toString(phase));
                    return;
                }
                client.gui.screen().onClose();
            }
            case 8 -> {
                if (client.player.isShiftKeyDown() || screen != null) return;
                aim(client, bot);
                client.gameMode.interact(client.player, bot, (EntityHitResult) client.hitResult, InteractionHand.MAIN_HAND);
            }
            case 9 -> {
                if (!(screen instanceof ContainerScreen)) return;
                var skin = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.getMessage().getContents() instanceof TranslatableContents text
                                && text.getKey().equals("gui.openysm_showcase.showcase.bot.skin")).findFirst().orElse(null);
                if (skin == null) return;
                var event = new MouseButtonEvent(skin.getX() + skin.getWidth() / 2.0, skin.getY() + skin.getHeight() / 2.0,
                        new MouseButtonInfo(0, 0));
                check(screen.mouseClicked(event, false) && client.gui.screen() instanceof MaidModelScreen, "GCA skin click failed");
                check(client.player.containerMenu == client.player.inventoryMenu, "GCA inventory left open");
                pickerTarget(client.gui.screen(), bot);
            }
            case 10 -> {
                screen.onClose();
                connection.sendCommand("player ProbeBot action");
            }
            case 11 -> {
                if (!wheel(screen, bot)) return;
                if (Signals.has("test-audience") && !Signals.has("viewer-ready")) {
                    if (!Signals.has("bot-surface")) Signals.write("bot-surface", target.currentLook().model());
                    return;
                }
                request = target.changeTexture(target.currentLook(), "accent");
            }
            case 12 -> {
                if (ShowcaseMaidClient.pending(request)) return;
                check(target.currentTexture().equals("accent") && target.locked()
                        && ShowcaseMaidClient.playback(bot).action().equals("extra2"), "Texture change lost playback");
                neighbor = ShowcaseMaidClient.bind(side);
                check(neighbor != null && neighbor.mode() == Mode.PUBLIC && neighbor.inheritsDefaultMode(), "Edited neighboring bot");
                request = neighbor.setMode(Mode.LOCAL);
            }
            case 13 -> {
                if (ShowcaseMaidClient.pending(request)) return;
                check(neighbor.mode() == Mode.LOCAL, ShowcaseMaidClient.status(request));
                request = neighbor.selectModel(BundledModels.key("misc/3_default_boy"), "", null);
            }
            case 14 -> {
                check(ShowcaseMaidClient.status(request).equals("maid_local_applied"), ShowcaseMaidClient.status(request));
                if (neighbor.currentLook() == null) return;
                request = neighbor.setMode(Mode.VANILLA);
            }
            case 15 -> {
                if (ShowcaseMaidClient.pending(request)) return;
                check(neighbor.mode() == Mode.VANILLA && neighbor.currentLook() == null && neighbor.hasLocalOverride(),
                        "Vanilla erased the private selection");
                check(wheel(screen, bot), "Neighbor update closed wheel");
                Signals.write("bot-wheel", "ready");
            }
            case 16 -> {
                if (ShowcaseMaidClient.canEdit(bot) || screen != null) return;
                check(!target.active() && target.setMode(Mode.VANILLA) == 0, "Stale edit survived revocation");
                check(ShowcaseMaidClient.peekLook(bot) != null, "Permission loss removed public body");
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidSelect(90_001,
                        bot.getId(), bot.getUUID(), LookProtocol.MaidAction.VANILLA, "", "")));
            }
            case 17 -> {
                if (++deniedTicks < 20) return;
                check(ShowcaseMaidClient.peekLook(bot) != null, "Server accepted an unauthorized mode change");
                connection.sendCommand("tp ProbeBot ~ ~ ~1024");
            }
            case 18 -> { return; } // Wait for vanilla to remove the remote player.
            case 19 -> {
                if (ShowcaseMaidClient.peekLook(bot) == null) return;
                check(bot != outlined && !target.active() && !ShowcaseMaidClient.canEdit(bot), "Rebound a stale target");
                Signals.write("bot-pass", "Carpet: public default, OP changes/stale check, builtin draws, non-OP denied, OP skin/upload/off-camera wheel/extra2/lock/outline/Z, "
                        + "texture, adjacent local bot, restore, revocation, denied packet, re-track OK; GCA click="
                        + Signals.has("test-gca"));
            }
        }
        Signals.write("bot-phase", Integer.toString(++phase));
    }

    private static ShowcaseMaidClient.Target pickerTarget(Screen screen, RemotePlayer bot) {
        try {
            var field = MaidModelScreen.class.getDeclaredField("target");
            field.setAccessible(true);
            var binding = (ShowcaseMaidClient.Target) field.get(screen);
            check(binding.living() == bot, "Picker bound to the wrong bot");
            return binding;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static boolean wheel(Screen screen, RemotePlayer bot) {
        if (!(screen instanceof AnimationRouletteScreen || screen instanceof ModernAnimationRouletteScreen)) return false;
        try {
            var field = screen.getClass().getDeclaredField("animatableModel");
            field.setAccessible(true);
            check(((AnimatableEntity<?>) field.get(screen)).getEntity() == bot, "Wrong wheel entity");
            return true;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void aim(Minecraft client, RemotePlayer bot) {
        client.player.lookAt(EntityAnchorArgument.Anchor.EYES, bot.position().add(0, 1, 0));
        ((MaidPickingInvoker) client).showcase$pick(1.0f);
        check(client.hitResult instanceof EntityHitResult hit && hit.getEntity() == bot, "Picking missed the bot");
    }

    private static void key(Minecraft client, int key, int action) {
        ((MaidKeyboardInvoker) client.keyboardHandler).showcase$press(client.getWindow().handle(), action,
                new KeyEvent(key, glfwGetKeyScancode(key), action == GLFW_RELEASE && key == GLFW_KEY_LEFT_SHIFT ? 0 : GLFW_MOD_SHIFT));
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
