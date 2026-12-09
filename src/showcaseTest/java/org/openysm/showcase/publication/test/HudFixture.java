package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.client.gui.DisclaimerScreen;
import org.openysm.showcase.client.gui.ExtraPlayerConfigScreen;
import org.openysm.showcase.client.gui.ExtraPlayerRenderScreen;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.config.ExtraPlayerRenderConfig.Settings;
import org.openysm.showcase.config.LoadingStateConfig;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionRow;

/** Drives the actual disclaimer, settings and paper-doll screens on the client thread. */
final class HudFixture {
    private static final String FIRST_PERSON = "enable_first_person_appearance";

    private HudFixture() {}

    static void edit(Minecraft client, boolean save) {
        var before = ExtraPlayerRenderConfig.read();
        var screen = new ExtraPlayerRenderScreen(null);
        client.gui.setScreen(screen);
        int width = client.getWindow().getGuiScaledWidth();
        int height = client.getWindow().getGuiScaledHeight();
        var initial = ExtraPlayerRenderConfig.clampPlacement(before.x(), before.y(), before.scale(), width, height);
        drag(screen, initial.x() + 2, initial.y() + 2, 19, 0, 1);

        var scale = (AbstractSliderButton) screen.children().stream()
                .filter(AbstractSliderButton.class::isInstance).findFirst().orElseThrow();
        click(screen, scale.getX() + 4, scale.getY() + scale.getHeight() / 2.0);
        double minScale = ExtraPlayerRenderConfig.MIN_SCALE;
        var resized = ExtraPlayerRenderConfig.clampPlacement(before.x(), before.y(), minScale, width, height);
        drag(screen, resized.x() + 2, resized.y() + 2, width * 2, height * 2, 0);
        var visibility = (AbstractWidget) screen.children().stream().filter(CycleButton.class::isInstance)
                .findFirst().orElseThrow();
        clickCenter(screen, visibility);
        check(ExtraPlayerRenderConfig.read().equals(before), "draft changed live HUD settings");

        String key = "gui.openysm_showcase.config." + (save ? "save" : "cancel");
        clickCenter(screen, widget(screen, key));
        check(client.gui.screen() == null, "HUD editor did not close");
        var clamped = ExtraPlayerRenderConfig.clampPlacement(Integer.MAX_VALUE, Integer.MAX_VALUE, minScale, width, height);
        var expected = save ? new Settings(!before.shown(), clamped.x(), clamped.y(), minScale,
                ExtraPlayerRenderConfig.normalizeYaw(before.yaw() + 38)) : before;
        check(ExtraPlayerRenderConfig.read().equals(expected), "HUD save/cancel lost settings or placement bounds");
    }

    private static AbstractWidget widget(Screen screen, String key) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(w -> w.getMessage().getContents() instanceof TranslatableContents text && key.equals(text.getKey()))
                .findFirst().orElseThrow();
    }

    static void acknowledgeDisclaimer(Minecraft client) {
        var screen = new DisclaimerScreen();
        client.gui.setScreen(screen);
        var checkbox = (Checkbox) widget(screen, "gui.openysm_showcase.disclaimer.read");
        check(!checkbox.selected(), "Fresh client already acknowledged the disclaimer");
        clickCenter(screen, checkbox);
        clickCenter(screen, widget(screen, "gui.openysm_showcase.disclaimer.close"));
        check(client.gui.screen() instanceof PlayerModelScreen, "Acknowledgement did not open the model picker");
    }

    static void editSettings(Minecraft client, String action) {
        var parent = client.gui.screen() instanceof PlayerModelScreen picker ? picker : null;
        var screen = new SettingsScreen(action.equals("apply") ? parent : null);
        client.gui.setScreen(screen);
        switch (action) {
            case "apply" -> {
                screen.draft("general", "disable_self_hands", true);
                check(Boolean.FALSE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person appearance must default to off");
                screen.toggleFirstPerson();
                check(Boolean.TRUE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person checkbox did not toggle");
                screen.draft("rendering", "disable_player_render_third_person", true);
                screen.draft("misc", "loading_state_position", LoadingStateConfig.Position.BOTTOM_RIGHT);
            }
            case "save" -> screen.draft("general", "sound_volume", 63.0);
            case "cancel" -> {
                var volume = screen.option("general", "sound_volume");
                Object saved = volume.get();
                screen.showGeneral();
                screen.draft("general", "sound_volume", 17.0);
                clickCenter(screen, widget(screen, "gui.openysm_showcase.config.undo"));
                check(volume.get().equals(saved) && !volume.isDirty(), "Undo did not reset the settings draft");
                screen.draft("general", "sound_volume", 19.0);
                screen.toggleFirstPerson();
                check(Boolean.FALSE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person checkbox did not toggle off");
            }
            default -> throw new IllegalArgumentException("Unknown settings action: " + action);
        }
        clickCenter(screen, widget(screen, "gui.openysm_showcase.config." + action));
        check(client.gui.screen() == (action.equals("apply") ? screen : null), "Settings screen did not handle " + action);
    }

    static void checkSettings(Minecraft client) {
        var disclaimer = new DisclaimerScreen();
        client.gui.setScreen(disclaimer);
        check(((Checkbox) widget(disclaimer, "gui.openysm_showcase.disclaimer.read")).selected(),
                "Client forgot the disclaimer acknowledgement");
        var screen = new SettingsScreen(null);
        client.gui.setScreen(screen);
        check(screen.option("general", "disable_self_hands").get().equals(true), "Apply lost the hands setting");
        check(Boolean.TRUE.equals(screen.option("rendering", FIRST_PERSON).get()), "Saved first-person appearance did not survive reopening or restart");
        check(screen.option("rendering", "disable_player_render_third_person").get().equals(true), "Apply lost HUD third-person visibility");
        check(screen.option("misc", "loading_state_position").get() == LoadingStateConfig.Position.BOTTOM_RIGHT,
                "Apply lost the enum setting");
        check(screen.option("general", "sound_volume").get().equals(63.0), "Save lost sound volume or a draft leaked");
        client.gui.setScreen(null);
    }

    private static final class SettingsScreen extends ExtraPlayerConfigScreen {
        SettingsScreen(PlayerModelScreen parent) {
            super(parent);
        }

        void showGeneral() {
            selectGroup(groups.getFirst());
        }

        void toggleFirstPerson() {
            selectGroup(groups.stream().filter(g -> g.getTranslationKey().equals("rendering")).findFirst().orElseThrow());
            var row = activeRows.stream().filter(r -> r.getOption() == option("rendering", FIRST_PERSON)).findFirst().orElseThrow();
            click(this, row.getX() + row.getWidth() - 12, row.getY() + row.getHeight() / 2.0 - rowScrollDisplay);
        }

        Option<?> option(String group, String key) {
            String label = "gui.openysm_showcase.config." + key;
            return groups.stream().filter(g -> g.getTranslationKey().equals(group)).flatMap(g -> g.getRows().stream())
                    .filter(row -> row.getMessage().getContents() instanceof TranslatableContents text && label.equals(text.getKey()))
                    .map(OptionRow::getOption).findFirst().orElseThrow();
        }

        @SuppressWarnings("unchecked")
        <T> void draft(String group, String key, T value) {
            var option = option(group, key);
            check(option.get().getClass().isInstance(value), "Invalid settings fixture value for " + key);
            ((Option<T>) option).setPending(value);
        }
    }

    private static MouseButtonEvent event(double x, double y, int button) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0));
    }

    private static void drag(ExtraPlayerRenderScreen screen, double x, double y, int dx, int dy, int button) {
        check(screen.mouseClicked(event(x, y, button), false), "HUD preview did not accept grab");
        var end = event(x + dx, y + dy, button);
        check(screen.mouseDragged(end, dx, dy), "HUD preview did not accept drag");
        check(screen.mouseReleased(end), "HUD preview did not release drag");
    }

    private static void click(Screen screen, double x, double y) {
        var click = event(x, y, 0);
        check(screen.mouseClicked(click, false), "Fixture widget did not accept click");
        screen.mouseReleased(click);
    }

    private static void clickCenter(Screen screen, AbstractWidget widget) {
        click(screen, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
