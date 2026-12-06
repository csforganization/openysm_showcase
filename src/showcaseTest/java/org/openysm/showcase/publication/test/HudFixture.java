package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.client.gui.ExtraPlayerRenderScreen;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.config.ExtraPlayerRenderConfig.Settings;

/** Drives the actual paper-doll editor on the client thread. */
final class HudFixture {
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
        var button = screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents text && key.equals(text.getKey()))
                .findFirst().orElseThrow();
        clickCenter(screen, button);
        check(client.gui.screen() == null, "HUD editor did not close");
        var clamped = ExtraPlayerRenderConfig.clampPlacement(Integer.MAX_VALUE, Integer.MAX_VALUE, minScale, width, height);
        var expected = save ? new Settings(!before.shown(), clamped.x(), clamped.y(), minScale,
                ExtraPlayerRenderConfig.normalizeYaw(before.yaw() + 38)) : before;
        check(ExtraPlayerRenderConfig.read().equals(expected), "HUD save/cancel lost settings or placement bounds");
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

    private static void click(ExtraPlayerRenderScreen screen, double x, double y) {
        var click = event(x, y, 0);
        check(screen.mouseClicked(click, false), "HUD widget did not accept click");
        screen.mouseReleased(click);
    }

    private static void clickCenter(ExtraPlayerRenderScreen screen, AbstractWidget widget) {
        click(screen, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
