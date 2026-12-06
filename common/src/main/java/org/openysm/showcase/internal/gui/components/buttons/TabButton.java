package org.openysm.showcase.internal.gui.components.buttons;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import org.openysm.showcase.internal.gui.OptionGroup;

import java.util.function.Consumer;

public class TabButton extends AbstractWidget {
    private final OptionGroup group;
    private final Consumer<OptionGroup> onSelect;
    private boolean selected;
    private boolean horizontal;

    public TabButton(int x, int y, int width, int height, OptionGroup group, Consumer<OptionGroup> onSelect) {
        super(x, y, width, height, group.getTitle());
        this.group = group;
        this.onSelect = onSelect;
    }

    public OptionGroup getGroup() { return group; }
    public void setSelected(boolean selected) { this.selected = selected; }
    public void setHorizontal(boolean horizontal) { this.horizontal = horizontal; }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        int bg = selected ? 0x90171717 : (isHovered() ? 0x900B0B0B : 0x90000000);
        g.fill(getX(), getY(), getX() + width, getY() + height, bg);
        if (selected) {
            if (horizontal) g.fill(getX(), getY(), getX() + width, getY() + 1, -1);
            else g.fill(getX(), getY(), getX() + 1, getY() + height, -1);
        }
        var font = Minecraft.getInstance().font;
        int textX = horizontal ? getX() + Math.max(6, (width - font.width(getMessage())) / 2) : getX() + 10;
        g.text(font, getMessage(), textX, getY() + (height - 8) / 2, -1, false);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) { onSelect.accept(group); }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) { defaultButtonNarrationText(out); }
}
