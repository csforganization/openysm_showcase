package org.openysm.showcase.publication.test;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.sound.MaidSoundPackGui;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/** Drives the real Tsumugi menu and records only completed world body submissions. */
public final class MaidFixtureClient implements ClientModInitializer {
    private static final String PREFIX = "gui.openysm_showcase.showcase.maid.";
    private static final Map<UUID, Draw> DRAWS = new HashMap<>();
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final Map<UUID, Long> APPEARANCES = new ConcurrentHashMap<>();
    private record Draw(String body, long count, int cubes, String texture, float roll, boolean sitting, float walkSpeed) {}
    private final EntityMaid[] maids = new EntityMaid[2];
    private final EntityMaid[] previousMaids = new EntityMaid[2];
    private final UUID[] identities = new UUID[2];
    private final int[] instances = new int[2];
    private ClientLevel level;
    private int levelGeneration;

    private final String role = System.getProperty("showcase.test.role");
    private String lastAction = "";
    private String lastState = "";

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    public static void observeRequest() {
        REQUESTS.incrementAndGet();
    }

    public static void observeAppearance(UUID maid) {
        APPEARANCES.merge(maid, 1L, Long::sum);
    }

    public static void observe(EntityMaid maid, String body) {
        observe(maid, body, 0, "", Float.NaN, false, 0);
    }

    public static void observe(EntityMaid maid, String body, int cubes, String texture, float roll, boolean sitting, float walkSpeed) {
        if (Minecraft.getInstance().gui.screen() != null) return;
        DRAWS.compute(maid.getUUID(), (id, previous) ->
                new Draw(body, previous == null ? 1 : previous.count() + 1, cubes, texture, roll, sitting, walkSpeed));
    }

    private void tick(Minecraft client) {
        var policy = ShowcaseClient.policy();
        if (client.level == null || client.player == null || policy == null) return;
        if (level != client.level) {
            level = client.level;
            levelGeneration++;
        }
        String ids = Signals.read("maid-ids");
        String[] parts = ids.split(" ");
        for (int i = 0; i < maids.length; i++) {
            var entity = parts.length == 2 ? level.getEntity(Integer.parseInt(parts[i])) : null;
            maids[i] = entity instanceof EntityMaid maid ? maid : null;
            if (maids[i] != null && maids[i] != previousMaids[i]) {
                previousMaids[i] = maids[i];
                identities[i] = maids[i].getUUID();
                instances[i]++;
            }
        }
        String action = Signals.read("action-" + role);
        boolean applied = !action.isEmpty() && !action.equals(lastAction) && apply(client, action.split(" "));
        var state = new StringBuilder();
        state.append("policy=").append(policy.maidModels() && !policy.operator()).append('\n');
        var pos = client.player.position();
        state.append("playerPos=").append(pos).append('\n');
        double expectedZ = role.equals("Publisher") ? 5.7 : 4.7;
        state.append("onStage=").append(pos.distanceToSqr(8, 81.25, expectedZ) < 0.25).append('\n');
        state.append("tracked=").append(maids[0] != null).append(',').append(maids[1] != null).append('\n');
        state.append("level=").append(level.dimension().identifier()).append(':').append(levelGeneration).append('\n');
        state.append("screen=").append(client.gui.screen() == null ? "world" : client.gui.screen().getClass().getSimpleName()).append('\n');
        state.append("requests=").append(REQUESTS.get()).append('\n');
        state.append("width=").append(client.getWindow().getGuiScaledWidth()).append('\n');
        state.append("height=").append(client.getWindow().getGuiScaledHeight()).append('\n');
        state.append("offers=").append(WireTap.OFFERS.get()).append('\n');
        state.append("up=").append(WireTap.UP_BYTES.get()).append('\n');
        state.append("pulls=").append(WireTap.PULLS.get()).append('\n');
        state.append("down=").append(WireTap.DOWN_BYTES.get()).append('\n');
        var upload = WireTap.upload;
        if (upload != null) state.append("result=").append(upload.intent()).append(':').append(upload.ok())
                .append(':').append(upload.status()).append('\n');
        for (int i = 0; i < maids.length; i++) {
            var maid = maids[i];
            var uuid = identities[i];
            if (uuid == null) continue;
            state.append("uuid").append(i).append('=').append(uuid).append('\n');
            state.append("appearances").append(i).append('=').append(APPEARANCES.getOrDefault(uuid, 0L)).append('\n');
            state.append("instance").append(i).append('=').append(instances[i]).append('\n');
            if (maid != null) {
                state.append("maidPos").append(i).append('=').append(maid.position()).append('\n');
                state.append("inRange").append(i).append('=').append(client.player.distanceToSqr(maid) < 25).append('\n');
                state.append("owned").append(i).append('=').append(maid.isOwnedBy(client.player)).append('\n');
                state.append("edit").append(i).append('=').append(ShowcaseMaidClient.canEdit(maid)).append('\n');
                state.append("model").append(i).append('=').append(ShowcaseMaidClient.currentModel(maid)).append('\n');
                state.append("texture").append(i).append('=').append(ShowcaseMaidClient.currentTexture(maid)).append('\n');
            }
            var draw = DRAWS.get(uuid);
            if (draw != null) {
                state.append("draw").append(i).append('=').append(draw.body()).append('\n');
                state.append("draws").append(i).append('=').append(draw.count()).append('\n');
                state.append("cubes").append(i).append('=').append(draw.cubes()).append('\n');
                state.append("textureDraw").append(i).append('=').append(draw.texture()).append('\n');
                state.append("roll").append(i).append('=').append(draw.roll()).append('\n');
                state.append("sitting").append(i).append('=').append(draw.sitting()).append('\n');
                state.append("walkSpeed").append(i).append('=').append(draw.walkSpeed()).append('\n');
            }
        }
        String next = state.toString();
        if (!next.equals(lastState)) {
            Signals.write("state-" + role, next);
            lastState = next;
        }
        if (applied) {
            lastAction = action;
            Signals.write("applied-" + role, action);
        }
    }

    private boolean apply(Minecraft client, String[] action) {
        Screen screen = client.gui.screen();
        switch (action[0]) {
            case "open" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null) return false;
                var packet = new OpenMaidGuiPackage(maid.getId());
                check(ClientPlayNetworking.canSend(packet.type()), "Missing native Tsumugi open channel");
                ClientPlayNetworking.send(packet);
            }
            case "sound", "picker" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> panel)) return false;
                check(panel.getMaid() == maids[Integer.parseInt(action[1])], "Native menu opened a different maid");
                var sound = (AbstractWidget) field(AbstractMaidContainerGui.class, panel, "sound");
                int left = (int) field(AbstractContainerScreen.class, panel, "leftPos");
                int top = (int) field(AbstractContainerScreen.class, panel, "topPos");
                var picker = panel.getEventAddButtons().get("openysm_showcase:maid_model");
                check(picker != null && panel.children().contains(sound) && panel.children().contains(picker),
                        "Original Sound or Showcase widget is missing from native menu children");
                check(sound.getX() == left + 52 && picker.getX() == left + 42 && sound.getY() == top + 14
                        && picker.getY() == sound.getY() && sound.getWidth() == 9 && sound.getHeight() == 9
                        && picker.getWidth() == 9 && picker.getHeight() == 9, "Unexpected native Sound/Showcase layout");
                if (action[0].equals("sound")) {
                    click(panel, sound);
                    check(client.gui.screen() instanceof MaidSoundPackGui, "Native Sound button failed to open sound packs");
                } else {
                    click(panel, picker);
                    check(client.gui.screen() instanceof MaidModelScreen, "Showcase icon failed to open the maid picker");
                }
            }
            case "choose" -> {
                check(screen instanceof MaidModelScreen, "Expected the maid model picker");
                var search = screen.children().stream().filter(EditBox.class::isInstance)
                        .map(EditBox.class::cast).findFirst().orElseThrow();
                if (!search.getValue().equals(action[1])) {
                    search.setValue("");
                    click(screen, search);
                    // PlayerModelScreen rebuilds its filtered cards on real typing, not on EditBox.setValue.
                    action[1].codePoints().forEach(codepoint ->
                            check(screen.charTyped(new CharacterEvent(codepoint)), "Picker did not accept search input"));
                    screen.mouseClicked(new MouseButtonEvent(0, 0, new MouseButtonInfo(0, 0)), false);
                }
                var card = widget(screen, candidate -> candidate instanceof ModelButton model
                        && model.targetModelId().endsWith(action[1]));
                if (card == null) return false;
                click(screen, card);
                check(client.gui.screen() instanceof ModernPlayerTextureScreen, "Model card did not open the real preview");
            }
            case "preview" -> {
                check(screen instanceof ModernPlayerTextureScreen, "Expected the shared texture and animation preview");
                var preview = (ModernPlayerTextureScreen) screen;
                preview.selectTexture(action[1]);
                preview.selectAnimation(action[2]);
                check(preview.currentTextureName().equals(action[1]) && preview.currentAnimation().equals(action[2]),
                        "Preview did not retain selected texture and animation");
            }
            case "private-only" -> {
                check(screen instanceof ModernPlayerTextureScreen, "Expected the shared texture preview while out of reach");
                check(widget(screen, buttonKey(PREFIX + "apply")) != null, "Local Apply unavailable out of reach");
                var share = widget(screen, buttonKey(PREFIX + "share"), false);
                check(share != null && !share.active, "Share must be disabled when out of reach");
                var restore = widget(screen, buttonKey(PREFIX + "restore"), false);
                check(restore == null || !restore.active, "Server restore must be unavailable when out of reach");
            }
            case "preview-back", "picker-back" -> {
                boolean preview = action[0].equals("preview-back");
                check(preview ? screen instanceof ModernPlayerTextureScreen : screen instanceof MaidModelScreen,
                        "Unexpected screen for " + action[0]);
                screen.onClose();
                if (preview) check(client.gui.screen() instanceof MaidModelScreen, "Preview Back did not return to picker");
                else if (action[1].equals("world")) check(client.gui.screen() == null, "Out-of-reach picker did not close to world");
            }
            case "apply", "share", "clear_local", "restore", "confirm", "cancel" -> {
                boolean confirm = action[0].equals("confirm") || action[0].equals("cancel");
                check(confirm ? screen instanceof ConfirmScreen : screen instanceof ModernPlayerTextureScreen,
                        "Unexpected preview screen for " + action[0]);
                String key = switch (action[0]) {
                    case "confirm" -> PREFIX + "share";
                    case "cancel" -> "gui.cancel";
                    default -> PREFIX + action[0];
                };
                var button = widget(screen, buttonKey(key));
                if (button == null) return false;
                click(screen, button);
                if (action[0].equals("share")) {
                    check(client.gui.screen() instanceof ConfirmScreen, "Server upload skipped confirmation");
                }
            }
            case "window" -> client.getWindow().setWindowed(Integer.parseInt(action[1]), Integer.parseInt(action[2]));
            case "close-native" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> panel)) return false;
                check(panel.getMaid() == maids[Integer.parseInt(action[1])], "Back reopened a different native maid menu");
                panel.onClose();
            }
            case "deny-reset" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null) return false;
                check(!ShowcaseMaidClient.canEdit(maid) && client.player.distanceToSqr(maid) < 25,
                        "Expected an in-range ordinary cross-owner viewer");
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidSelect(90_001,
                        maid.getId(), maid.getUUID(), LookProtocol.MaidAction.RESET, "", "")));
            }
            case "screenshot" -> Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(Signals.path("maid-" + action[1] + ".png"));
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            });
            default -> throw new IllegalStateException("Unknown maid fixture action " + action[0]);
        }
        return true;
    }

    private static Object field(Class<?> type, Object instance, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Missing verified native field " + name, error);
        }
    }

    private static Predicate<AbstractWidget> buttonKey(String key) {
        return button -> button.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key);
    }

    private static AbstractWidget widget(Screen screen, Predicate<AbstractWidget> matches) {
        return widget(screen, matches, true);
    }

    private static AbstractWidget widget(Screen screen, Predicate<AbstractWidget> matches, boolean active) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(button -> button.visible && (!active || button.active) && matches.test(button)).findFirst().orElse(null);
    }

    private static void click(Screen screen, AbstractWidget button) {
        check(button.active && button.visible, "Inactive widget " + button.getMessage().getString());
        var event = new MouseButtonEvent(button.getX() + button.getWidth() / 2.0,
                button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(0, 0));
        check(screen.mouseClicked(event, false), "Screen did not consume widget click: " + button.getMessage().getString());
        screen.mouseReleased(event);
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException(detail);
    }
}
