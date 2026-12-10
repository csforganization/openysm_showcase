package org.openysm.showcase.client.gui.button;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Optional;

public class FlatColorButton extends Button {
    private boolean selected;
    private List<Component> tooltip;

    public FlatColorButton(int x, int y, int width, int height, Component component, OnPress onPress) {
        super(x, y, width, height, component, onPress, DEFAULT_NARRATION);
    }

    public FlatColorButton setTooltipText(String key) {
        this.tooltip = List.of(Component.translatable(key));
        return this;
    }

    public FlatColorButton setTooltipLines(List<Component> lines) {
        this.tooltip = lines;
        return this;
    }

    public void renderTooltip(GuiGraphicsExtractor graphics, Screen screen, int mouseX, int mouseY) {
        if (isHovered() && tooltip != null) {
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, tooltip, Optional.empty(), mouseX, mouseY);
        }
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY();
        graphics.fill(x, y, x + width, y + height, selected ? -14774017 : -12369342);
        if (isHoveredOrFocused()) {
            graphics.horizontalLine(x, x + width - 1, y, -790560);
            graphics.horizontalLine(x, x + width - 1, y + height - 1, -790560);
            graphics.verticalLine(x, y + 1, y + height - 2, -790560);
            graphics.verticalLine(x + width - 1, y + 1, y + height - 2, -790560);
        }
        GuiText.scrolling(graphics, Minecraft.getInstance().font, getMessage(), x + 2, y, x + width - 2, y + height, 0xFFF3EEE0);
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }
}
