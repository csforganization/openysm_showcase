package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.resource.models.ModelPackData;
import org.openysm.showcase.client.ClientModelManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.apache.commons.lang3.StringUtils;

public class PackIconButton extends Button {
    private static final Identifier DEFAULT_PACK_ICON = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/default_pack_icon.png");
    private final ModelPackData packData;

    public PackIconButton(int x, int y, int width, int height, ModelPackData packData, OnPress onPress) {
        super(x, y, width, height, Component.literal(ModelMetadataPresenter.getLocalizedString(packData, "name", packData.getName())), onPress, DEFAULT_NARRATION);
        this.packData = packData;
    }

    public String packPath() {
        return this.packData.getPath();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), right = x + width, bottom = y + height, center = x + width / 2;
        graphics.fill(x, y, right, bottom, -6598176);
        Identifier icon = packData.getTexture() == null ? DEFAULT_PACK_ICON : ClientModelManager.getPackIconLocation(packData);
        graphics.blit(RenderPipelines.GUI_TEXTURED, icon, x, y, 0.0f, 0.0f, width, height, width, height);
        var lines = font.split(getMessage(), 45);
        if (lines.size() > 1) {
            graphics.text(font, lines.get(0), center - font.width(lines.get(0)) / 2, bottom - 19, 0xFF555555, false);
            graphics.text(font, lines.get(1), center - font.width(lines.get(1)) / 2, bottom - 10, 0xFF555555, false);
        } else {
            graphics.text(font, getMessage(), center - font.width(getMessage()) / 2, bottom - 15, 0xFF555555, false);
        }
        if (isHoveredOrFocused()) {
            graphics.horizontalLine(x, right - 1, y, -1982745);
            graphics.horizontalLine(x, right - 1, bottom - 1, -1982745);
            graphics.verticalLine(x, y + 1, bottom - 2, -1982745);
            graphics.verticalLine(right - 1, y + 1, bottom - 2, -1982745);
        }
    }

    public void renderDescription(GuiGraphicsExtractor graphics, Screen screen, int mouseX, int mouseY) {
        if (!isHovered()) return;
        String description = ModelMetadataPresenter.getLocalizedString(packData, "description", packData.getDescription());
        if (StringUtils.isNotBlank(description)) {
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, Component.literal(description), mouseX, mouseY);
        }
    }
}
