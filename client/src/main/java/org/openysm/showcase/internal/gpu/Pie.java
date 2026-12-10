package org.openysm.showcase.internal.gpu;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Extracts solid GUI sectors without an immediate-mode shader or framebuffer access. */
public final class Pie {
    public static final float tau = (float) (Math.PI * 2.0);

    private Pie() {}

    public static void draw(GuiGraphicsExtractor graphics, float centerX, float centerY,
                            float innerRadius, float outerRadius, float startAngle, float endAngle, int argb) {
        float sweep = endAngle - startAngle;
        if (sweep <= 0.0f || outerRadius <= innerRadius || outerRadius <= 0.0f || (argb >>> 24) == 0) {
            return;
        }
        boolean full = sweep >= tau;
        boolean reflex = sweep > Math.PI;
        double sx = Math.cos(startAngle), sy = Math.sin(startAngle);
        double ex = Math.cos(endAngle), ey = Math.sin(endAngle);
        double innerSq = (double) Math.max(0.0f, innerRadius) * Math.max(0.0f, innerRadius);
        double outerSq = (double) outerRadius * outerRadius;
        int minY = (int) Math.floor(centerY - outerRadius);
        int maxY = (int) Math.ceil(centerY + outerRadius);
        for (int y = minY; y < maxY; ++y) {
            double dy = y + 0.5 - centerY;
            double remaining = outerSq - dy * dy;
            if (remaining <= 0.0) continue;
            double reach = Math.sqrt(remaining);
            int minX = (int) Math.ceil(centerX - reach - 0.5);
            int maxX = (int) Math.floor(centerX + reach - 0.5);
            int start = minX;
            for (int x = minX; x <= maxX; ++x) {
                double dx = x + 0.5 - centerX;
                boolean afterStart = sx * dy - sy * dx >= 0.0;
                boolean beforeEnd = dx * ey - dy * ex > 0.0;
                boolean inArc = full || (reflex ? afterStart || beforeEnd : afterStart && beforeEnd);
                if (!inArc || dx * dx + dy * dy < innerSq) {
                    if (start < x) graphics.fill(start, y, x, y + 1, argb);
                    start = x + 1;
                }
            }
            if (start <= maxX) graphics.fill(start, y, maxX + 1, y + 1, argb);
        }
    }
}
