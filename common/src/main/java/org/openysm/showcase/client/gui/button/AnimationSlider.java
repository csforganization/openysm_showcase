package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.gui.ISpecialWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.text.DecimalFormat;
import java.util.function.DoubleConsumer;

public class AnimationSlider extends RangedSliderWidget implements ISpecialWidget {
    private static final Identifier ROULETTE_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/roulette.png");
    private static final DecimalFormat DECIMAL_FORMAT = new DecimalFormat("#.##");
    private final DoubleConsumer onChange;

    public AnimationSlider(int x, int y, Component component, double currentValue,
                           double stepSize, double minValue, double maxValue, DoubleConsumer onChange) {
        super(x, y, 115, 15, component, Component.empty(), minValue, maxValue, currentValue, stepSize, 0, true);
        this.onChange = onChange;
    }

    @Override
    protected void applyValue() {
        onChange.accept(getValue());
    }

    @Override
    public String getValueString() { return DECIMAL_FORMAT.format(getValue()); }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        blitWithBorder(graphics, ROULETTE_TEXTURE, getX(), getY(), 0, getTextureY() + 24, width, height, 200, 15, 2, 3, 2, 2);
        int handleX = getX() + (int) (this.value * (width - 8));
        blitWithBorder(graphics, ROULETTE_TEXTURE, handleX, getY(), 0, getHandleTextureY() + 24, 8, height, 200, 15, 2, 3, 2, 2);
        int color = 0xFFFFFF | (Mth.ceil(alpha * 255.0F) << 24);
        graphics.centeredText(Minecraft.getInstance().font, getMessage(), getX() + width / 2, getY() + (height - 8) / 2, color);
    }
}
