package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.resource.models.AuthorInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class AuthorButton extends Button {
    private final AuthorInfo authorInfo;
    private final ModelAssembly modelAssembly;
    private final Identifier resourceLocation;
    private final int authorIndex;
    private final List<Component> componentList = new ArrayList<>();
    private int selectedContactIndex = -1;
    private final Screen parentScreen;

    public AuthorButton(int x, int y, AuthorInfo authorInfo, ModelAssembly modelAssembly, Identifier resourceLocation, int authorIndex, Screen screen) {
        super(x, y, 70, 130, Component.empty(), button -> {}, DEFAULT_NARRATION);
        this.authorInfo = authorInfo;
        this.modelAssembly = modelAssembly;
        this.resourceLocation = resourceLocation;
        this.authorIndex = authorIndex;
        this.parentScreen = screen;
        renderTooltip(false);
    }

    public static AuthorButton createAuthorButton(int x, int y, Screen screen) {
        return new AuthorButton(x, y, null, null, null, -1, screen);
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Font font = Minecraft.getInstance().font;
        int x = getX(), y = getY();
        boolean hasAuthor = authorInfo != null && modelAssembly != null && resourceLocation != null;
        graphics.fill(x, y, x + width, y + height, hasAuthor && isHoveredOrFocused() ? -1892652116 : -1891417534);
        if (!hasAuthor) {
            graphics.centeredText(font, Component.literal("......"), x + width / 2, y + height / 2, 0xFFAAAAAA);
            return;
        }
        graphics.blit(RenderPipelines.GUI_TEXTURED, resourceLocation, x + 3, y + 3, 0.0f, 0.0f, 64, 64, 64, 64);
        String prefix = "metadata.authors.%d.".formatted(authorIndex);
        String name = ModelMetadataPresenter.getLocalizedModelString(modelAssembly, prefix + "name", authorInfo.getName());
        String role = ModelMetadataPresenter.getLocalizedModelString(modelAssembly, prefix + "role", authorInfo.getRole());
        String comment = ModelMetadataPresenter.getLocalizedModelString(modelAssembly, prefix + "comment", authorInfo.getComment());
        GuiText.scrolling(graphics, font, Component.literal(name), x + 2, y + 72, x + width - 2, y + 82, 0xFFFFAA00);
        graphics.centeredText(font, role, x + 35, y + 82, 0xFF55FF55);
        drawWrappedText(graphics, Component.literal(comment), x + 3, y + 95, 64, -1);
    }

    public void drawWrappedText(GuiGraphicsExtractor graphics, FormattedText text, int x, int y, int wrapWidth, int color) {
        Font font = Minecraft.getInstance().font;
        for (var line : font.split(text, wrapWidth)) {
            graphics.text(font, line, x, y, color, false);
            y += 9;
            if (y > getY() + height) return;
        }
    }

    public void refreshContactComponents(GuiGraphicsExtractor graphics, Screen screen, int mouseX, int mouseY) {
        if (isHovered() && !componentList.isEmpty()) {
            graphics.setTooltipForNextFrame(Minecraft.getInstance().font, componentList, Optional.empty(), mouseX, mouseY);
        } else if (selectedContactIndex != -1) {
            selectedContactIndex = -1;
            renderTooltip(false);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0 || authorInfo == null || authorInfo.getContact().isEmpty()) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        if (scrollY > 0 && selectedContactIndex > 0) {
            --selectedContactIndex;
            renderTooltip(false);
        } else if (scrollY < 0 && selectedContactIndex < authorInfo.getContact().size() - 1) {
            ++selectedContactIndex;
            renderTooltip(false);
        }
        return true;
    }

    private void renderTooltip(boolean copied) {
        if (authorInfo == null) return;
        componentList.clear();
        for (int i = 0; i < authorInfo.getContact().size(); ++i) {
            var line = Component.literal(authorInfo.getContact().getKeyAt(i) + ": " + authorInfo.getContact().getValueAt(i));
            if (i == selectedContactIndex) line.append(Component.literal(copied ? " ✓" : " ◀").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
            componentList.add(line);
        }
        if (!componentList.isEmpty()) {
            componentList.add(Component.translatable("gui.openysm_showcase.model.info.contact.click_hint").withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    @Override
    public void onPress(InputWithModifiers input) {
        if (authorInfo == null) return;
        int i = Math.max(0, selectedContactIndex);
        if (i >= authorInfo.getContact().size()) return;
        String link = authorInfo.getContact().getValueAt(i);
        if (link == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (link.startsWith("http://") || link.startsWith("https://")) {
            mc.gui.setScreen(new ConfirmLinkScreen(confirmed -> {
                if (confirmed) Util.getPlatform().openUri(link);
                mc.gui.setScreen(this.parentScreen);
            }, link, true));
            return;
        }
        mc.keyboardHandler.setClipboard(link);
        selectedContactIndex = i;
        renderTooltip(true);
    }
}
