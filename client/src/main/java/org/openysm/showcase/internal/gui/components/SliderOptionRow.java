package org.openysm.showcase.internal.gui.components;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionRow;

import java.text.DecimalFormat;

public class SliderOptionRow extends OptionRow<Double> {
    private final double min;
    private final double max;
    private final double step;
    private final String suffix;
    private final DecimalFormat format;
    private boolean dragging;

    public SliderOptionRow(int x, int y, int width, int height, Option<Double> option, double min, double max, double step, String suffix) {
        super(x, y, width, height, option);
        this.min = Math.min(min, max);
        this.max = Math.max(min, max);
        this.step = Math.max(step, 0.0D);
        this.suffix = suffix == null ? "" : suffix;
        this.format = new DecimalFormat(this.step >= 1.0D ? "0" : "0.0");
    }

    @Override
    protected int controlWidth() { return Mth.clamp(width / 2, 100, 260); }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int cx = controlX(), cy = controlY(), cw = controlWidth(), ch = controlHeight();
        g.fill(cx, cy, cx + cw, cy + ch, blendBg(isMouseOverControl(mouseX, mouseY) || dragging, 0x41000000));
        drawOutline(g, cx, cy, cw, ch, 0x90FFFFFF);
        double value = option.get() == null ? min : option.get();
        double t = max == min ? 0.0D : Mth.clamp((value - min) / (max - min), 0.0D, 1.0D);
        int fillW = (int) (t * (cw - 2));
        g.fill(cx + 1, cy + 1, cx + 1 + fillW, cy + ch - 1, 0x50FFFFFF);
        g.centeredText(Minecraft.getInstance().font, Component.literal(format.format(value) + suffix), cx + cw / 2, cy + (ch - 8) / 2, -1);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (isMouseOverControl(event.x(), event.y())) {
            dragging = true;
            updateFromMouse(event.x());
        }
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        if (dragging) updateFromMouse(event.x());
    }

    @Override
    public void onRelease(MouseButtonEvent event) { dragging = false; }

    private void updateFromMouse(double mouseX) {
        double t = Mth.clamp((mouseX - controlX() - 1) / (controlWidth() - 2), 0.0D, 1.0D);
        double raw = min + t * (max - min);
        if (step > 0.0D) raw = step * Math.round(raw / step);
        option.setPending(Mth.clamp(raw, min, max));
    }
}
