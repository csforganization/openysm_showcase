package org.openysm.showcase.internal.gui.components;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionRow;

public class BooleanOptionRow extends OptionRow<Boolean> {
    public BooleanOptionRow(int x, int y, int width, int height, Option<Boolean> option) {
        super(x, y, width, height, option);
    }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int size = Math.min(controlHeight(), 14);
        int cx = controlX() + controlWidth() - size;
        int cy = controlY() + (controlHeight() - size) / 2;
        g.fill(cx, cy, cx + size, cy + size, blendBg(isMouseOverControl(mouseX, mouseY), 0xFF1A1A1A));
        drawOutline(g, cx, cy, size, size, -1);
        if (option.get()) g.fill(cx + 3, cy + 3, cx + size - 3, cy + size - 3, -1);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (isMouseOverControl(event.x(), event.y())) option.setPending(!option.get());
    }
}
