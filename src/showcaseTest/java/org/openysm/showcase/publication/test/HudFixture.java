package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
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
import org.openysm.showcase.config.LodStrength;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionRow;
import org.openysm.showcase.publication.test.mixin.ModelMenuTooltipAccessor;

import static org.lwjgl.glfw.GLFW.GLFW_KEY_A;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;

/** Drives the actual disclaimer, settings and paper-doll screens on the client thread. */
final class HudFixture {
    private static final String FIRST_PERSON = "enable_first_person_appearance";
    private static final String HIDE_ELYTRA = "hide_vanilla_elytra";
    private static final String MODEL_MEMORY = "showcase_model_memory";
    private static final String CACHE_EXPIRY = "showcase_cache_expiry";
    private static final String LOD = "lod_optimization";
    private static final String[] LOD_SETTINGS = {"lod_strength", "lod_crowd_trigger",
            "lod_crowd_count", "lod_distance_trigger", "lod_distance_blocks", "lod_fps_trigger", "lod_min_fps"};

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
        var picker = (PlayerModelScreen) client.gui.screen();
        var gear = picker.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(w -> w instanceof ModelMenuTooltipAccessor accessor && accessor.showcase$getTooltip() != null
                        && accessor.showcase$getTooltip().stream().anyMatch(line -> line.getContents() instanceof TranslatableContents text
                        && text.getKey().equals("gui.openysm_showcase.config")))
                .findFirst().orElseThrow();
        clickCenter(picker, gear);
        var settings = client.gui.screen();
        check(settings instanceof ExtraPlayerConfigScreen, "Model picker gear did not open player settings");
        clickCenter(settings, widget(settings, "gui.openysm_showcase.config.cancel"));
        check(client.gui.screen() == picker, "Cancelling settings did not return to the model picker");
    }

    static void editSettings(Minecraft client, String action) {
        var parent = client.gui.screen() instanceof PlayerModelScreen picker ? picker : null;
        var screen = new SettingsScreen(action.equals("apply") || action.equals("invalid") ? parent : null);
        client.gui.setScreen(screen);
        switch (action) {
            case "invalid" -> {
                screen.resize(320, 200);
                screen.checkInvalidPerformance(client);
                clickCenter(screen, widget(screen, "gui.openysm_showcase.config.cancel"));
                check(client.gui.screen() == parent, "Invalid performance draft could not be cancelled");
                return;
            }
            case "apply" -> {
                screen.draft("general", "disable_self_hands", true);
                check(Boolean.FALSE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person appearance must default to off");
                screen.toggleRendering(FIRST_PERSON);
                check(Boolean.TRUE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person checkbox did not toggle");
                check(Boolean.FALSE.equals(screen.option("rendering", HIDE_ELYTRA).get()), "Elytra hiding must default to off");
                screen.toggleRendering(HIDE_ELYTRA);
                check(Boolean.TRUE.equals(screen.option("rendering", HIDE_ELYTRA).get()), "Elytra checkbox did not toggle");
                screen.draft("rendering", "disable_player_render_third_person", true);
                screen.draft("misc", "loading_state_position", LoadingStateConfig.Position.BOTTOM_RIGHT);
                screen.showPerformance();
                screen.typePerformance(MODEL_MEMORY, "64");
                screen.typePerformance(CACHE_EXPIRY, "0");
                screen.checkPerformance(64, 0);
                screen.editLod(client);
            }
            case "save" -> {
                screen.draft("general", "sound_volume", 63.0);
                screen.showPerformance();
                screen.checkPerformance(64, 0);
                screen.typePerformance(CACHE_EXPIRY, "7");
                screen.checkPerformance(64, 7);
                screen.checkLod(true);
                screen.togglePerformance(LOD);
                screen.checkLod(false);
            }
            case "cancel" -> {
                var volume = screen.option("general", "sound_volume");
                Object saved = volume.get();
                screen.showGeneral();
                screen.draft("general", "sound_volume", 17.0);
                clickCenter(screen, widget(screen, "gui.openysm_showcase.config.undo"));
                check(volume.get().equals(saved) && !volume.isDirty(), "Undo did not reset the settings draft");
                screen.draft("general", "sound_volume", 19.0);
                screen.toggleRendering(FIRST_PERSON);
                check(Boolean.FALSE.equals(screen.option("rendering", FIRST_PERSON).get()), "First-person checkbox did not toggle off");
                screen.toggleRendering(HIDE_ELYTRA);
                check(Boolean.FALSE.equals(screen.option("rendering", HIDE_ELYTRA).get()), "Elytra checkbox did not toggle off");
                screen.showPerformance();
                screen.typePerformance(MODEL_MEMORY, "32");
                screen.checkPerformance(32, 7);
            }
            default -> throw new IllegalArgumentException("Unknown settings action: " + action);
        }
        clickCenter(screen, widget(screen, "gui.openysm_showcase.config." + action));
        check(client.gui.screen() == (action.equals("apply") ? screen : null), "Settings screen did not handle " + action);
        if (action.equals("apply")) {
            screen.checkPerformance(64, 0);
            check(!screen.option("performance", MODEL_MEMORY).isDirty() && !screen.option("performance", CACHE_EXPIRY).isDirty(),
                    "Apply did not commit the performance drafts");
            screen.checkLod(true);
            for (String key : LOD_SETTINGS) check(!screen.option("performance", key).isDirty(), "Apply left a dirty LOD draft: " + key);
        }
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
        check(Boolean.TRUE.equals(screen.option("rendering", HIDE_ELYTRA).get()), "Saved Elytra visibility did not survive cancelling, reopening or restart");
        check(screen.option("rendering", "disable_player_render_third_person").get().equals(true), "Apply lost HUD third-person visibility");
        check(screen.option("misc", "loading_state_position").get() == LoadingStateConfig.Position.BOTTOM_RIGHT,
                "Apply lost the enum setting");
        check(screen.option("general", "sound_volume").get().equals(63.0), "Save lost sound volume or a draft leaked");
        screen.checkPerformance(64, 7);
        screen.showPerformance();
        screen.checkLod(false);
        screen.togglePerformance(LOD);
        screen.checkLod(true);
        clickCenter(screen, widget(screen, "gui.openysm_showcase.config.undo"));
        screen.checkLod(false);
        client.gui.setScreen(null);
    }

    private static final class SettingsScreen extends ExtraPlayerConfigScreen {
        SettingsScreen(PlayerModelScreen parent) {
            super(parent);
        }

        void showGeneral() {
            selectGroup(groups.getFirst());
        }

        void toggleRendering(String key) {
            selectGroup(groups.stream().filter(g -> g.getTranslationKey().equals("rendering")).findFirst().orElseThrow());
            var row = optionRow("rendering", key);
            check(activeRows.contains(row), "Hidden/inactive rendering row: " + key);
            click(this, row.getX() + row.getWidth() - 12, row.getY() + row.getHeight() / 2.0 - rowScrollDisplay);
        }

        void showPerformance() {
            var tab = tabButtons.stream().filter(button -> button.getGroup().getTranslationKey().equals("performance"))
                    .findFirst().orElseThrow();
            click(this, tab.getX() + tab.getWidth() / 2.0 - (compactTabs ? tabScrollDisplay : 0),
                    tab.getY() + tab.getHeight() / 2.0 - (compactTabs ? 0 : tabScrollDisplay));
            check(activeGroup == tab.getGroup(), "Performance tab did not open");
        }

        private OptionRow<?> showPerformanceRow(String key) {
            var row = optionRow("performance", key);
            check(activeRows.contains(row), "Hidden/inactive performance row: " + key);
            int center = row.getY() + row.getHeight() / 2;
            // Settle the scroll offset immediately so controls can be clicked in a single fixture tick.
            if (center - rowScrollDisplay < rowAreaTop || center - rowScrollDisplay >= rowAreaBottom) {
                rowScrollOffset = Math.clamp(center - (rowAreaTop + rowAreaBottom) / 2, 0, maxRowScroll);
                rowScrollDisplay = rowScrollOffset;
            }
            return row;
        }

        void togglePerformance(String key) {
            var row = showPerformanceRow(key);
            click(this, row.getRight() - 12, row.getY() + row.getHeight() / 2.0 - rowScrollDisplay);
        }

        void typePerformance(String key, String value) {
            var row = showPerformanceRow(key);
            // The field is right-aligned, just to the left of its unit label.
            click(this, row.getRight() - 64, row.getY() + row.getHeight() / 2.0 - rowScrollDisplay);
            check(getFocused() == row, "Could not focus the performance field " + key);
            check(keyPressed(new KeyEvent(GLFW_KEY_A, 0, GLFW_MOD_CONTROL)), "Could not select " + key);
            check(keyPressed(new KeyEvent(GLFW_KEY_BACKSPACE, 0, 0)), "Could not clear " + key);
            for (int point : value.codePoints().toArray()) {
                check(charTyped(new CharacterEvent(point)), "Could not type into " + key);
            }
        }

        private void checkLodRows(boolean expanded) {
            check(Boolean.valueOf(expanded).equals(option("performance", LOD).get()), "Unexpected LOD master value");
            for (String key : LOD_SETTINGS) {
                check(activeRows.contains(optionRow("performance", key)) == expanded, "Unexpected LOD row visibility: " + key);
            }
        }

        void checkLod(boolean expanded) {
            checkLodRows(expanded);
            checkLodValues(LodStrength.HIGH, true, false, true, 11, 27, 45);
        }

        private void checkLodValues(LodStrength strength, boolean crowd, boolean distance, boolean fps,
                                    int count, int blocks, int minimumFps) {
            Object[] expected = {strength, crowd, count, distance, blocks, fps, minimumFps};
            for (int i = 0; i < expected.length; i++) {
                String key = LOD_SETTINGS[i];
                check(expected[i].equals(option("performance", key).get()), "Unexpected LOD value: " + key);
            }
        }

        void editLod(Minecraft client) {
            checkLodRows(false);
            togglePerformance(LOD);
            checkLodRows(true);
            checkLodValues(LodStrength.EXTREME, true, true, true, 8, 8, 48);
            for (var strength : new LodStrength[]{LodStrength.QUALITY, LodStrength.LOW, LodStrength.MEDIUM,
                    LodStrength.EXTREME, LodStrength.HIGH}) {
                var row = showPerformanceRow("lod_strength");
                togglePerformance("lod_strength");
                check(row.isOverlayOpen(), "LOD menu did not open");
                int top = row.getY() + (row.getHeight() - 16) / 2 - (int) rowScrollDisplay;
                int y = top + 16 + 72 <= height ? top + 16 : Math.max(0, top - 72);
                click(this, row.getRight() - 22, y + 8 + strength.ordinal() * 14);
                check(row.getOption().get() == strength && !row.isOverlayOpen(), "Failed to select " + strength);
            }
            togglePerformance("lod_distance_trigger");
            togglePerformance("lod_crowd_trigger");
            check(Boolean.FALSE.equals(option("performance", "lod_crowd_trigger").get()), "Crowd toggle did not change");
            togglePerformance("lod_crowd_trigger");
            togglePerformance("lod_fps_trigger");
            check(Boolean.FALSE.equals(option("performance", "lod_fps_trigger").get()), "FPS toggle did not change");
            togglePerformance("lod_fps_trigger");
            typePerformance("lod_crowd_count", "11");
            rejectPerformance(client, "lod_distance_blocks", "1");
            typePerformance("lod_distance_blocks", "2");
            check(Integer.valueOf(2).equals(option("performance", "lod_distance_blocks").get()), "2 blocks must be valid");
            typePerformance("lod_distance_blocks", "27");
            rejectPerformance(client, "lod_min_fps", "241");
            togglePerformance(LOD);
            checkLodRows(false);
            check(canApply(), "Hidden unfinished LOD input blocked other settings");
            togglePerformance(LOD);
            checkLodRows(true);
            check(option("performance", "lod_min_fps").get() == null && !canApply(), "Collapsed invalid LOD draft was lost");
            typePerformance("lod_min_fps", "45");
            togglePerformance(LOD);
            checkLod(false);
            togglePerformance(LOD);
            checkLod(true);
        }

        void checkPerformance(int memory, int expiry) {
            check(Integer.valueOf(memory).equals(option("performance", MODEL_MEMORY).get()),
                    "Expected model memory " + memory);
            check(Integer.valueOf(expiry).equals(option("performance", CACHE_EXPIRY).get()),
                    "Expected cache expiry " + expiry);
        }

        void checkInvalidPerformance(Minecraft client) {
            showPerformance();
            checkPerformance(64, 14);
            for (String invalid : new String[]{"0", "4097"}) rejectPerformance(client, MODEL_MEMORY, invalid);
            typePerformance(MODEL_MEMORY, "4096");
            checkPerformance(4096, 14);
            for (String invalid : new String[]{"", "-1", "2147483648"}) rejectPerformance(client, CACHE_EXPIRY, invalid);
            typePerformance(CACHE_EXPIRY, "2147483647");
            checkPerformance(4096, Integer.MAX_VALUE);
            clickCenter(this, undoBtn);
            checkPerformance(64, 14);
        }

        private void rejectPerformance(Minecraft client, String key, String invalid) {
            typePerformance(key, invalid);
            check(option("performance", key).get() == null, "Accepted invalid " + key + ": " + invalid);
            // A disabled button may ignore the click; an active button must still reject the draft.
            tryClick(this, applyBtn.getX() + applyBtn.getWidth() / 2.0, applyBtn.getY() + applyBtn.getHeight() / 2.0);
            tryClick(this, saveBtn.getX() + saveBtn.getWidth() / 2.0, saveBtn.getY() + saveBtn.getHeight() / 2.0);
            check(client.gui.screen() == this, "Invalid " + key + " closed the settings screen");
        }

        private OptionRow<?> optionRow(String group, String key) {
            String label = "gui.openysm_showcase.config." + key;
            return groups.stream().filter(g -> g.getTranslationKey().equals(group)).flatMap(g -> g.getRows().stream())
                    .filter(row -> row.getMessage().getContents() instanceof TranslatableContents text && label.equals(text.getKey()))
                    .findFirst().orElseThrow();
        }

        Option<?> option(String group, String key) {
            return optionRow(group, key).getOption();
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

    private static boolean tryClick(Screen screen, double x, double y) {
        var click = event(x, y, 0);
        boolean accepted = screen.mouseClicked(click, false);
        screen.mouseReleased(click);
        return accepted;
    }

    private static void click(Screen screen, double x, double y) {
        check(tryClick(screen, x, y), "Fixture widget did not accept click");
    }

    private static void clickCenter(Screen screen, AbstractWidget widget) {
        click(screen, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
