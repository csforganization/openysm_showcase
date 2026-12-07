package org.openysm.showcase.client.gui;

import com.electronwill.nightconfig.core.io.WritingException;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.GeneralConfig;

public class DisclaimerScreen extends Screen {
    private static final SystemToast.SystemToastId SAVE_FAILED = new SystemToast.SystemToastId();
    private Checkbox checkbox;
    private int textX;
    private int textY;
    private int textWidth;

    public DisclaimerScreen() {
        super(Component.literal("Disclaimer GUI"));
    }

    @Override
    protected void init() {
        clearWidgets();
        textWidth = Math.max(1, Math.min(400, width - 10));
        int totalHeight = font.split(Component.translatable("gui.openysm_showcase.disclaimer.text"), textWidth).size() * 9 + 70;
        textX = (width - textWidth) / 2;
        textY = (height - totalHeight) / 2;
        Component read = Component.translatable("gui.openysm_showcase.disclaimer.read");
        checkbox = Checkbox.builder(read, font)
                .pos((width - font.width(read) - 20) / 2, textY + totalHeight - 50)
                .selected(!GeneralConfig.DISCLAIMER_SHOW.get())
                .build();
        addRenderableWidget(checkbox);
        addRenderableWidget(Button.builder(Component.translatable("gui.openysm_showcase.disclaimer.close"), button -> {
            if (checkbox.selected()) {
                try {
                    GeneralConfig.acknowledgeDisclaimer();
                } catch (WritingException failure) {
                    OpenYsmShowcase.LOGGER.warn("Could not save disclaimer acknowledgement", failure);
                    SystemToast.addOrUpdate(minecraft.gui.toastManager(), SAVE_FAILED,
                            Component.translatable("gui.openysm_showcase.config.save_failed"),
                            Component.translatable("gui.openysm_showcase.config.save_retry"));
                    return;
                }
                minecraft.gui.setScreen(new PlayerModelScreen());
            } else {
                minecraft.gui.setScreen(null);
            }
        }).size(300, 20).pos((width - 300) / 2, textY + totalHeight - 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int y = textY;
        for (var line : font.split(Component.translatable("gui.openysm_showcase.disclaimer.text"), textWidth)) {
            graphics.text(font, line, textX, y, -1);
            y += 9;
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }
}
