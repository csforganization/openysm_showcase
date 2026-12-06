package org.openysm.showcase.internal.gui.components.buttons;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public class FooterButton extends AbstractWidget {
    private final Runnable onPress;

    public FooterButton(int x, int y, int width, int height, Component label, Runnable onPress) {
        super(x, y, width, height, label);
        this.onPress = onPress;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int bg = !active ? 0x90282828 : (isHovered() ? 0x90171717 : 0x90000000);
        g.fill(getX(), getY(), getX() + width, getY() + height, bg);
        var font = Minecraft.getInstance().font;
        g.text(font, getMessage(), getX() + (width - font.width(getMessage())) / 2, getY() + (height - 8) / 2,
                active ? 0xFFFFFFFF : 0xFF888888, false);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (active) onPress.run();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
}
