package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class IconButton extends FlatColorButton {
    private static final Identifier ICON_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/icon.png");
    private final int iconU;
    private final int iconV;

    public IconButton(int x, int y, int width, int height, int iconU, int iconV, OnPress onPress) {
        super(x, y, width, height, Component.empty(), onPress);
        this.iconU = iconU;
        this.iconV = iconV;
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractContents(graphics, mouseX, mouseY, partialTick);
        graphics.blit(RenderPipelines.GUI_TEXTURED, ICON_TEXTURE, getX() + (width - 16) / 2,
                getY() + (height - 16) / 2, iconU, iconV, 16, 16, 256, 256);
    }
}
