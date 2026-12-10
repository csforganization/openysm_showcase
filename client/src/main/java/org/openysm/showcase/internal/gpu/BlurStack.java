package org.openysm.showcase.internal.gpu;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** GUI panel fallback for the removed framebuffer-capture blur. */
public final class BlurStack {
    private BlurStack() {}

    public static void fillPanel(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                 int radius, int tint) {
        if (left >= right || top >= bottom) return;
        int r = Math.max(0, Math.min(radius, Math.min(right - left, bottom - top) / 2));
        if (top + r < bottom - r) graphics.fill(left, top + r, right, bottom - r, tint);
        for (int row = 0; row < r; ++row) {
            double dy = r - (row + 0.5);
            int inset = (int) Math.round(r - Math.sqrt(r * r - dy * dy));
            graphics.fill(left + inset, top + row, right - inset, top + row + 1, tint);
            graphics.fill(left + inset, bottom - row - 1, right - inset, bottom - row, tint);
        }
    }
}
