package org.openysm.showcase.publication.test;

import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.sound.MaidSoundPackGui;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Drives the real Tsumugi menu and records only completed world body submissions. */
public final class MaidFixtureClient implements ClientModInitializer {
    private static final String PREFIX = "gui.openysm_showcase.showcase.maid.";
    private static final Map<UUID, Draw> DRAWS = new HashMap<>();
    private record Draw(String body, long count) {}

    private final String role = System.getProperty("showcase.test.role");
    private String lastAction = "";
    private String lastState = "";
    private EntityMaid[] maids;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    public static void observe(EntityMaid maid, String body) {
        if (Minecraft.getInstance().gui.screen() != null) return;
        DRAWS.compute(maid.getUUID(), (id, previous) -> new Draw(body, previous == null ? 1 : previous.count() + 1));
    }

    private void tick(Minecraft client) {
        var policy = ShowcaseClient.policy();
        if (client.level == null || client.player == null || policy == null) return;
        String ids = Signals.read("maid-ids");
        var parts = ids.split(" ");
        var first = ids.isEmpty() ? null : client.level.getEntity(Integer.parseInt(parts[0]));
        var second = ids.isEmpty() ? null : client.level.getEntity(Integer.parseInt(parts[1]));
        maids = first instanceof EntityMaid left && second instanceof EntityMaid right
                ? new EntityMaid[]{left, right} : null;
        String action = Signals.read("action-" + role);
        if (maids != null && !action.isEmpty() && !action.equals(lastAction) && apply(client, action.split(" "))) {
            lastAction = action;
            Signals.write("applied-" + role, action);
        }
        var state = new StringBuilder();
        state.append("policy=").append(policy.maidModels() && !policy.operator()).append('\n');
        var pos = client.player.position();
        state.append("playerPos=").append(pos).append('\n');
        double expectedZ = role.equals("Publisher") ? 5.7 : 4.7;
        state.append("onStage=").append(pos.distanceToSqr(8, 81.25, expectedZ) < 0.25).append('\n');
        state.append("tracked=").append(first instanceof EntityMaid).append(',').append(second instanceof EntityMaid).append('\n');
        state.append("offers=").append(WireTap.OFFERS.get()).append('\n');
        state.append("up=").append(WireTap.UP_BYTES.get()).append('\n');
        state.append("pulls=").append(WireTap.PULLS.get()).append('\n');
        state.append("down=").append(WireTap.DOWN_BYTES.get()).append('\n');
        var upload = WireTap.upload;
        if (upload != null) state.append("result=").append(upload.intent()).append(':').append(upload.ok())
                .append(':').append(upload.status()).append('\n');
        for (int i = 0; maids != null && i < maids.length; i++) {
            var maid = maids[i];
            var draw = DRAWS.get(maid.getUUID());
            state.append("uuid").append(i).append('=').append(maid.getUUID()).append('\n');
            state.append("inRange").append(i).append('=').append(client.player.distanceToSqr(maid) < 25).append('\n');
            state.append("owned").append(i).append('=').append(maid.isOwnedBy(client.player)).append('\n');
            state.append("edit").append(i).append('=').append(ShowcaseMaidClient.canEdit(maid)).append('\n');
            state.append("model").append(i).append('=').append(ShowcaseMaidClient.currentModel(maid)).append('\n');
            state.append("texture").append(i).append('=').append(ShowcaseMaidClient.currentTexture(maid)).append('\n');
            if (draw != null) {
                state.append("draw").append(i).append('=').append(draw.body()).append('\n');
                state.append("draws").append(i).append('=').append(draw.count()).append('\n');
            }
        }
        String next = state.toString();
        if (!next.equals(lastState)) {
            Signals.write("state-" + role, next);
            lastState = next;
        }
    }

    private boolean apply(Minecraft client, String[] action) {
        Screen screen = client.gui.screen();
        switch (action[0]) {
            case "open" -> {
                var packet = new OpenMaidGuiPackage(maids[Integer.parseInt(action[1])].getId());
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
                if (!search.getValue().equals("maid-")) search.setValue("maid-");
                var left = widget(screen, row("maid-a"));
                var right = widget(screen, row("maid-b"));
                if (left == null || right == null) return false;
                click(screen, action[1].equals("maid-a") ? left : right);
                var texture = widget(screen, row(action[2]));
                if (texture == null) return false;
                click(screen, texture);
            }
            case "apply", "share", "clear_local", "restore", "confirm", "cancel", "back" -> {
                boolean confirm = action[0].equals("confirm") || action[0].equals("cancel");
                check(confirm ? screen instanceof ConfirmScreen : screen instanceof MaidModelScreen, "Unexpected picker screen for " + action[0]);
                String key = switch (action[0]) {
                    case "confirm" -> PREFIX + "share";
                    case "cancel" -> "gui.cancel";
                    case "back" -> "gui.back";
                    default -> PREFIX + action[0];
                };
                var button = widget(screen, candidate -> candidate.getMessage().getContents() instanceof TranslatableContents text
                        && text.getKey().equals(key));
                if (button == null) return false;
                click(screen, button);
                if (action[0].equals("share")) {
                    check(client.gui.screen() instanceof ConfirmScreen, "Server upload skipped confirmation");
                }
            }
            case "close-native" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> panel)) return false;
                check(panel.getMaid() == maids[Integer.parseInt(action[1])], "Back reopened a different native maid menu");
                panel.onClose();
            }
            case "deny-reset" -> {
                var maid = maids[Integer.parseInt(action[1])];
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

    private static Predicate<AbstractWidget> row(String name) {
        return button -> button.getMessage().getString().replaceFirst("^✓ ", "").equals(name);
    }

    private static AbstractWidget widget(Screen screen, Predicate<AbstractWidget> matches) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(button -> button.visible && button.active && matches.test(button)).findFirst().orElse(null);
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
