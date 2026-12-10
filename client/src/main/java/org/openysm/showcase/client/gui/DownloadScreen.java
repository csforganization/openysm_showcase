package org.openysm.showcase.client.gui;

import org.openysm.showcase.client.gui.button.FlatColorButton;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class DownloadScreen extends Screen {
    private final PlayerModelScreen parentScreen;

    public DownloadScreen(PlayerModelScreen modelScreen) {
        super(Component.literal("YSM Config GUI"));
        this.parentScreen = modelScreen;
    }

    @Override
    protected void init() {
        addRenderableWidget(new FlatColorButton((this.width - 420) / 2 + 5, (this.height - 235) / 2, 80, 18,
                Component.translatable("gui.openysm_showcase.model.return"), button -> Minecraft.getInstance().gui.setScreen(parentScreen)));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.centeredText(this.font, "Coming Soooooooooooooooooooooooooon™", this.width / 2, (this.height / 2) - 5,
                0xffaa0000);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }
}
