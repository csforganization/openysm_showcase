package org.openysm.showcase.client.gui;

import org.openysm.showcase.model.ModelStoragePaths;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

public class OpenModelFolderScreen extends Screen {
    private final PlayerModelScreen parentScreen;

    public OpenModelFolderScreen(PlayerModelScreen modelScreen) {
        super(Component.literal("Open Model Folder"));
        this.parentScreen = modelScreen;
    }

    @Override
    protected void init() {
        int x = (this.width - 310) / 2;
        int y = (this.height / 2) + 60;
        clearWidgets();
        addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.open_model_folder.open"), button ->
                Util.getPlatform().openFile(ModelStoragePaths.CLIENT_CUSTOM.toFile())).bounds(x, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.model.return"), button ->
                Minecraft.getInstance().gui.setScreen(parentScreen)).bounds(x + 160, y, 150, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int textWidth = Math.max(1, Math.min(400, this.width - 10));
        int y = (this.height / 2) - 80;
        for (var line : font.split(Component.translatable("gui.openysm_showcase.open_model_folder.tips"), textWidth)) {
            graphics.text(font, line, (this.width - textWidth) / 2, y, -1);
            y += 9;
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }
}
