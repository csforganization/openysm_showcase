package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.gui.ISpecialWidget;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.function.Consumer;

@Environment(EnvType.CLIENT)
public class ConfigCheckBox extends AbstractButton implements ISpecialWidget {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/roulette.png");
    private final Consumer<Boolean> onChange;
    private boolean stateTriggered;

    public ConfigCheckBox(int x, int y, int width, Component component, Consumer<Boolean> onChange) {
        super(x, y, width, 12, component);
        this.onChange = onChange;
    }

    public ConfigCheckBox(int x, int y, Component component, Consumer<Boolean> onChange) {
        this(x, y, 115, component, onChange);
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, getX(), getY(), stateTriggered ? 128 : 0, isHovered() ? 12 : 0,
                width, height, 256, 256);
        graphics.text(Minecraft.getInstance().font, getMessage(), getX() + 14, getY() + 2, -1, false);
    }

    public void setStateTriggered(boolean state) {
        stateTriggered = state;
    }

    public boolean isStateTriggered() {
        return stateTriggered;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        stateTriggered = !stateTriggered;
        onChange.accept(stateTriggered);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
