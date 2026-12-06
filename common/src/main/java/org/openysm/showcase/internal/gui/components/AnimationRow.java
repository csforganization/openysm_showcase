package org.openysm.showcase.internal.gui.components;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.internal.gui.OptionRow;

public final class AnimationRow extends OptionRow<Object> {
    public final String animKey;
    private final ModernPlayerTextureScreen owner;

    public AnimationRow(int x, int y, int width, int height, String animKey, ModernPlayerTextureScreen owner) {
        super(x, y, width, height, null);
        this.animKey = animKey;
        this.owner = owner;
        String i18nKey = "gui.openysm_showcase.texture.button." + animKey.replace(':', '.');
        setMessage(net.minecraft.locale.Language.getInstance().has(i18nKey) ? Component.translatable(i18nKey) : Component.literal(animKey));
    }

    public boolean matches(String lowerSearch) {
        return animKey.toLowerCase().contains(lowerSearch) || getMessage().getString().toLowerCase().contains(lowerSearch);
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        boolean selected = animKey.equals(owner.currentAnimation());
        int bg = selected ? 0x90333333 : (isHovered() ? 0x90171717 : 0x90000000);
        g.fill(getX(), getY(), getX() + width, getY() + height, bg);
        if (selected) g.fill(getX(), getY(), getX() + 2, getY() + height, -1);
        g.text(Minecraft.getInstance().font, getMessage(), getX() + 8, getY() + (height - 8) / 2, -1, false);
    }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {}

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) { owner.selectAnimation(animKey); }
}
