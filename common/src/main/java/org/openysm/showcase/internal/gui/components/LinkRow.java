package org.openysm.showcase.internal.gui.components;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.internal.gui.ModernModelInfoScreen;
import org.openysm.showcase.internal.gui.OptionRow;

public final class LinkRow extends OptionRow<Object> {
    private final ModernModelInfoScreen owner;
    private final String label;
    private final String url;

    public LinkRow(ModernModelInfoScreen owner, String label, String url) {
        super(0, 0, 0, 20, null);
        this.owner = owner;
        this.label = label;
        this.url = url;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(getX(), getY(), getX() + width, getY() + height, isHovered() ? 0x90171717 : 0x90000000);
        var font = Minecraft.getInstance().font;
        String i18nKey = "gui.openysm_showcase.url." + label;
        Component name = net.minecraft.locale.Language.getInstance().has(i18nKey) ? Component.translatable(i18nKey) : Component.literal(label);
        int textY = getY() + (height - 8) / 2;
        g.text(font, name.copy().withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE), getX() + 8, textY, -1, false);
        Component urlComp = Component.literal(url).withStyle(ChatFormatting.GRAY);
        int urlX = Math.max(getX() + 20 + font.width(name), getX() + width - font.width(urlComp) - 8);
        g.text(font, urlComp, urlX, textY, -1, false);
    }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) { owner.openUrlWithConfirm(url); }
}
