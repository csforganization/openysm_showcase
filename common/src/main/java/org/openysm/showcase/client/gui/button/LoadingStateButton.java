package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.config.LoadingStateConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class LoadingStateButton extends Button {
    public LoadingStateButton(int x, int y) {
        super(x, y, 100, 20, Component.empty(), button -> {}, DEFAULT_NARRATION);
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var font = Minecraft.getInstance().font;
        String sprite = !active ? "widget/button_disabled" : isHoveredOrFocused() ? "widget/button_highlighted" : "widget/button";
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Identifier.withDefaultNamespace(sprite), getX(), getY(), width, height);
        GuiText.scrolling(graphics, font, getMessage(), getX() + 2, getY(), getX() + width - 2, getY() + height,
                active ? 0xFFFFFFFF : 0xFFA0A0A0);
        graphics.text(font, Component.translatable("gui.openysm_showcase.config.loading_state_position"),
                getX() + 105, getY() + 6, -1, false);
    }

    @Override
    public Component getMessage() {
        return Component.literal(LoadingStateConfig.LOADING_STATE_POSITION.get().name());
    }

    @Override
    public void onPress(InputWithModifiers input) {
        var next = switch (LoadingStateConfig.LOADING_STATE_POSITION.get()) {
            case TOP_LEFT -> LoadingStateConfig.Position.TOP_CENTER;
            case TOP_CENTER -> LoadingStateConfig.Position.TOP_RIGHT;
            case TOP_RIGHT -> LoadingStateConfig.Position.BOTTOM_RIGHT;
            case BOTTOM_RIGHT -> LoadingStateConfig.Position.BOTTOM_CENTER;
            case BOTTOM_CENTER -> LoadingStateConfig.Position.BOTTOM_LEFT;
            case BOTTOM_LEFT -> LoadingStateConfig.Position.TOP_LEFT;
        };
        LoadingStateConfig.LOADING_STATE_POSITION.set(next);
    }
}
