package org.openysm.showcase.client.renderer;

import org.openysm.showcase.client.gui.ExtraPlayerRenderScreen;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.config.ExtraPlayerRenderConfig.Placement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.internal.api.client.HudOverlay;

public class ExtraPlayerOverlay implements HudOverlay {
    @Override
    public void render(GuiGraphicsExtractor guiGraphics, Font font, float partialTick, int screenWidth, int screenHeight) {
        Minecraft minecraft;
        LocalPlayer localPlayer;
        if (ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER.get() || (localPlayer = (minecraft = Minecraft.getInstance()).player) == null || (minecraft.gui.screen() instanceof ExtraPlayerRenderScreen)) {
            return;
        }
        if (ExtraPlayerRenderConfig.DISABLE_PLAYER_RENDER_THIRD_PERSON.get() && minecraft.options != null && !minecraft.options.getCameraType().isFirstPerson()) {
            return;
        }
        Placement placement = ExtraPlayerRenderConfig.clampPlacement(ExtraPlayerRenderConfig.PLAYER_POS_X.get(),
                ExtraPlayerRenderConfig.PLAYER_POS_Y.get(), ExtraPlayerRenderConfig.PLAYER_SCALE.get(), screenWidth, screenHeight);
        submitPreview(guiGraphics, localPlayer, placement, ExtraPlayerRenderConfig.PLAYER_YAW_OFFSET.get(), partialTick);
    }

    public static void submitPreview(GuiGraphicsExtractor graphics, LocalPlayer player, Placement placement,
                                     double yawOffset, float partialTick) {
        if (placement.scale() <= 0.0) return;
        // Large custom models may extend beyond the nominal paper-doll rectangle.
        graphics.enableScissor(0, 0, graphics.guiWidth(), graphics.guiHeight());
        try {
            ModelPreviewRenderer.submitPlayerOverlay(graphics, player, placement.x(), placement.y(),
                    (float) placement.scale(), (float) ExtraPlayerRenderConfig.normalizeYaw(yawOffset), partialTick);
        } finally {
            graphics.disableScissor();
        }
    }
}