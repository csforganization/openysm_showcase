package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SSetStarModelPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public class ModIconButton extends FlatColorButton {
    private static final Identifier ICON_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/icon.png");

    public ModIconButton(int x, int y) {
        super(x, y, 20, 20, Component.empty(), button -> {});
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractContents(graphics, mouseX, mouseY, partialTick);
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null) {
            PlayerCapability.get(localPlayer).ifPresent(cap -> StarModelsCapability.get(localPlayer).ifPresent(stars ->
                    graphics.blit(RenderPipelines.GUI_TEXTURED, ICON_TEXTURE, getX() + (width - 16) / 2,
                            getY() + (height - 16) / 2, ClientModelManager.isFavorite(cap.getModelId(), stars::containsModel) ? 16 : 0, 0, 16, 16, 256, 256)));
        }
    }

    private static void removeFavorite(StarModelsCapability stars, String key) {
        if (key == null || !stars.containsModel(key)) return;
        stars.removeModel(key);
        NetworkHandler.sendToServer(C2SSetStarModelPacket.remove(key));
    }

    @Override
    public void onPress(InputWithModifiers input) {
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null) {
            PlayerCapability.get(localPlayer).ifPresent(cap -> StarModelsCapability.get(localPlayer).ifPresent(stars -> {
                String modelId = cap.getModelId();
                boolean directory = ClientModelManager.isServerDirectoryModel(modelId);
                String key = ClientModelCatalog.favoriteKey(modelId, directory);
                if (ClientModelManager.isFavorite(modelId, stars::containsModel)) {
                    removeFavorite(stars, key);
                    removeFavorite(stars, ClientModelCatalog.legacyLocalFavoriteKey(modelId));
                    ClientModelManager.legacyBundledFavorites(modelId).forEach(alias -> removeFavorite(stars, alias));
                } else {
                    stars.addModel(key);
                    NetworkHandler.sendToServer(C2SSetStarModelPacket.add(key));
                }
            }));
        }
    }
}
