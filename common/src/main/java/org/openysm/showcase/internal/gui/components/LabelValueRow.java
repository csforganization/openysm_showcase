package org.openysm.showcase.internal.gui.components;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.internal.gui.OptionRow;

public final class LabelValueRow extends OptionRow<Object> {
    private final String labelKey;
    private final String value;

    public LabelValueRow(String labelKey, String value) {
        super(0, 0, 0, 18, null);
        this.labelKey = labelKey;
        this.value = value;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(getX(), getY(), getX() + width, getY() + height, 0x90000000);
        var font = Minecraft.getInstance().font;
        Component label = Component.translatable(labelKey).withStyle(ChatFormatting.AQUA);
        int textY = getY() + (height - 8) / 2;
        g.text(font, label, getX() + 8, textY, -1, false);
        g.text(font, Component.literal(value), getX() + 14 + font.width(label), textY, 0xFFCCCCCC, false);
    }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {}
}
