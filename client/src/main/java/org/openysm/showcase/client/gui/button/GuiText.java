package org.openysm.showcase.client.gui.button;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

final class GuiText {
    private GuiText() {}

    static void scrolling(GuiGraphicsExtractor graphics, Font font, Component text, int left, int top, int right, int bottom, int color) {
        int width = font.width(text);
        int y = (top + bottom - 9) / 2 + 1;
        if (width <= right - left) {
            graphics.text(font, text, (left + right - width) / 2, y, color);
            return;
        }
        int overflow = width - (right - left);
        double duration = Math.max(overflow * 0.5, 3.0);
        double phase = (1.0 - Math.cos(Util.getMillis() / 1000.0 / duration * 2.0 * Math.PI)) * 0.5;
        graphics.enableScissor(left, top, right, bottom);
        try {
            graphics.text(font, text, left - (int) (phase * overflow), y, color);
        } finally {
            graphics.disableScissor();
        }
    }
}
