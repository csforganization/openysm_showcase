package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.ModelMetadataPresenter;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SRequestSwitchModelPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

public class TextureButton extends Button {
    public final PlayerPreviewEntity previewEntity;
    public final ModelAssembly modelAssembly;

    public TextureButton(int x, int y, PlayerPreviewEntity previewEntity, ModelAssembly modelAssembly) {
        super(x, y, 54, 102, Component.empty(), button -> {}, DEFAULT_NARRATION);
        this.previewEntity = previewEntity;
        this.modelAssembly = modelAssembly;
    }

    @Override
    public void onPress(InputWithModifiers input) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            String texture = previewEntity.getCurrentTextureName();
            String model = previewEntity.getModelId();
            if (ShowcaseClient.texture(model, texture)) return;
            cap.setCurrentTexture(texture);
            if (YSMChannelClientImpl.isClientConnected() && !ClientOnlyMode.isForced() && !ClientModelCatalog.isLocalKey(model)) {
                YSMChannelClientImpl.sendToServer(new C2SRequestSwitchModelPacket(model, texture));
                return;
            }
            cap.initModelWithTexture(model, texture);
            ClientOnlySelection.save(model, texture);
        });
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var font = Minecraft.getInstance().font;
        int x = getX(), y = getY();
        graphics.fill(x, y, x + width, y + height, -12369342);
        renderPlayerPreview(graphics, partialTick);
        String texture = previewEntity.getCurrentTextureName();
        Component label = Component.literal(ModelMetadataPresenter.getLocalizedModelString(modelAssembly, "files.player.texture.%s".formatted(texture), texture));
        var lines = font.split(label, 50);
        if (lines.size() > 1) {
            graphics.text(font, lines.get(0), x + (width - font.width(lines.get(0))) / 2, y + height - 19, 0xFFF3EFE0, true);
            graphics.text(font, lines.get(1), x + (width - font.width(lines.get(1))) / 2, y + height - 10, 0xFFF3EFE0, true);
        } else {
            graphics.centeredText(font, label, x + width / 2, y + height - 15, 0xFFF3EEE0);
        }
        if (isHoveredOrFocused()) {
            graphics.horizontalLine(x, x + width - 1, y, -790560);
            graphics.horizontalLine(x, x + width - 1, y + height - 1, -790560);
            graphics.verticalLine(x, y + 1, y + height - 2, -790560);
            graphics.verticalLine(x + width - 1, y + 1, y + height - 2, -790560);
        }
    }

    public void renderPlayerPreview(GuiGraphicsExtractor graphics, float partialTick) {
        ModelPreviewRenderer.submitLivingEntityPreview(graphics, getX(), getY(), getX() + width, getY() + height - 20,
                35, partialTick, this.previewEntity, false, true);
    }
}
