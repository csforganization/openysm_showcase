package org.openysm.showcase.client.gui.button;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.text.DecimalFormat;

public class RangedSliderWidget extends AbstractSliderButton {
    private static final Identifier SLIDER = Identifier.withDefaultNamespace("widget/slider");
    private static final Identifier SLIDER_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/slider_highlighted");
    private static final Identifier HANDLE = Identifier.withDefaultNamespace("widget/slider_handle");
    private static final Identifier HANDLE_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/slider_handle_highlighted");

    protected Component prefix;
    protected Component suffix;
    protected double minValue;
    protected double maxValue;
    protected double stepSize;
    protected boolean drawString;
    private boolean canChangeValue;
    private final DecimalFormat format;

    public RangedSliderWidget(int x, int y, int width, int height, Component prefix, Component suffix, double minValue,
                              double maxValue, double currentValue, double stepSize, int precision, boolean drawString) {
        super(x, y, width, height, Component.empty(), 0D);
        this.prefix = prefix;
        this.suffix = suffix;
        this.minValue = minValue;
        this.maxValue = maxValue;
        this.stepSize = Math.abs(stepSize);
        this.value = snapToNearest(maxValue == minValue ? 0D : (currentValue - minValue) / (maxValue - minValue));
        this.drawString = drawString;
        if (stepSize == 0D) {
            precision = Mth.clamp(precision, 0, 4);
            this.format = new DecimalFormat(precision == 0 ? "0" : "0." + "0".repeat(precision));
        } else if (Mth.equal(this.stepSize, Math.floor(this.stepSize))) {
            this.format = new DecimalFormat("0");
        } else {
            this.format = new DecimalFormat(Double.toString(this.stepSize).replaceAll("\\d", "0"));
        }
        updateMessage();
    }

    public RangedSliderWidget(int x, int y, int width, int height, Component prefix, Component suffix, double minValue,
                              double maxValue, double currentValue, boolean drawString) {
        this(x, y, width, height, prefix, suffix, minValue, maxValue, currentValue, 1D, 0, drawString);
    }

    public double getValue() { return value * (maxValue - minValue) + minValue; }

    public void setValue(double value) {
        setSliderValue(maxValue == minValue ? 0D : (value - minValue) / (maxValue - minValue));
    }

    public String getValueString() { return format.format(getValue()); }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        canChangeValue = true;
        setValueFromMouse(event.x());
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        setValueFromMouse(event.x());
    }

    @Override
    public void setFocused(boolean focused) {
        super.setFocused(focused);
        canChangeValue = focused;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        boolean left = event.key() == GLFW.GLFW_KEY_LEFT;
        if (!left && event.key() != GLFW.GLFW_KEY_RIGHT) return false;
        if (minValue > maxValue) left = !left;
        float direction = left ? -1F : 1F;
        if (stepSize <= 0D) setSliderValue(value + direction / Math.max(1, width - 8));
        else setValue(getValue() + direction * stepSize);
        return true;
    }

    private void setValueFromMouse(double mouseX) {
        setSliderValue((mouseX - (getX() + 4)) / Math.max(1, width - 8));
    }

    private void setSliderValue(double value) {
        double old = this.value;
        this.value = snapToNearest(value);
        if (!Mth.equal(old, this.value)) applyValue();
        updateMessage();
    }

    private double snapToNearest(double value) {
        if (minValue == maxValue) return 0D;
        value = Mth.clamp(value, 0D, 1D);
        if (stepSize <= 0D) return value;
        value = stepSize * Math.round(Mth.lerp(value, minValue, maxValue) / stepSize);
        return Mth.map(Mth.clamp(value, Math.min(minValue, maxValue), Math.max(minValue, maxValue)), minValue, maxValue, 0D, 1D);
    }

    @Override
    protected void updateMessage() {
        setMessage(drawString ? Component.empty().append(prefix).append(getValueString()).append(suffix) : Component.empty());
    }

    @Override
    protected void applyValue() {}

    protected int getTextureY() { return isFocused() && !canChangeValue ? 20 : 0; }

    protected int getHandleTextureY() { return isHovered() || canChangeValue ? 60 : 40; }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, isFocused() && !canChangeValue ? SLIDER_HIGHLIGHTED : SLIDER,
                getX(), getY(), width, height);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, isHovered() || canChangeValue ? HANDLE_HIGHLIGHTED : HANDLE,
                getX() + (int) (value * (width - 8)), getY(), 8, height);
        int color = (active ? 0xFFFFFF : 0xA0A0A0) | Mth.ceil(alpha * 255.0F) << 24;
        GuiText.scrolling(graphics, Minecraft.getInstance().font, getMessage(), getX() + 2, getY(), getX() + width - 2, getY() + height, color);
    }

    // The custom roulette slider texture is a 256x256 atlas of nine-slice panels.
    protected void blitWithBorder(GuiGraphicsExtractor g, Identifier texture, int x, int y, int u, int v,
                                  int width, int height, int regionWidth, int regionHeight,
                                  int topBorder, int bottomBorder, int leftBorder, int rightBorder) {
        int fillerWidth = regionWidth - leftBorder - rightBorder;
        int fillerHeight = regionHeight - topBorder - bottomBorder;
        int canvasWidth = width - leftBorder - rightBorder;
        int canvasHeight = height - topBorder - bottomBorder;
        if (canvasWidth < 0 || canvasHeight < 0 || fillerWidth <= 0 || fillerHeight <= 0) return;
        blit(g, texture, x, y, u, v, leftBorder, topBorder);
        blit(g, texture, x + width - rightBorder, y, u + regionWidth - rightBorder, v, rightBorder, topBorder);
        blit(g, texture, x, y + height - bottomBorder, u, v + regionHeight - bottomBorder, leftBorder, bottomBorder);
        blit(g, texture, x + width - rightBorder, y + height - bottomBorder,
                u + regionWidth - rightBorder, v + regionHeight - bottomBorder, rightBorder, bottomBorder);
        for (int i = 0; i < canvasWidth; i += fillerWidth) {
            int w = Math.min(fillerWidth, canvasWidth - i);
            blit(g, texture, x + leftBorder + i, y, u + leftBorder, v, w, topBorder);
            blit(g, texture, x + leftBorder + i, y + height - bottomBorder, u + leftBorder, v + regionHeight - bottomBorder, w, bottomBorder);
            for (int j = 0; j < canvasHeight; j += fillerHeight) {
                blit(g, texture, x + leftBorder + i, y + topBorder + j, u + leftBorder, v + topBorder,
                        w, Math.min(fillerHeight, canvasHeight - j));
            }
        }
        for (int j = 0; j < canvasHeight; j += fillerHeight) {
            int h = Math.min(fillerHeight, canvasHeight - j);
            blit(g, texture, x, y + topBorder + j, u, v + topBorder, leftBorder, h);
            blit(g, texture, x + width - rightBorder, y + topBorder + j, u + regionWidth - rightBorder, v + topBorder, rightBorder, h);
        }
    }

    private static void blit(GuiGraphicsExtractor g, Identifier texture, int x, int y, int u, int v, int width, int height) {
        g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, width, height, 256, 256);
    }
}
