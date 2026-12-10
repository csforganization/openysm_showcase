package org.openysm.showcase.client.gui.button;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SSetStarModelPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.function.Supplier;

public class ModIconButton extends FlatColorButton {
    private static final Identifier ICON_TEXTURE = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "texture/icon.png");

    private final Supplier<String> modelId;

    public ModIconButton(int x, int y) {
        this(x, y, ModIconButton::playerModel);
    }

    public ModIconButton(int x, int y, Supplier<String> modelId) {
        super(x, y, 20, 20, Component.empty(), button -> {});
        this.modelId = modelId;
    }

    private static String playerModel() {
        var player = Minecraft.getInstance().player;
        return player == null ? "" : PlayerCapability.get(player).map(PlayerCapability::getModelId).orElse("");
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractContents(graphics, mouseX, mouseY, partialTick);
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        String id = modelId.get();
        if (localPlayer != null && !id.isEmpty()) {
            StarModelsCapability.get(localPlayer).ifPresent(stars ->
                    graphics.blit(RenderPipelines.GUI_TEXTURED, ICON_TEXTURE, getX() + (width - 16) / 2,
                            getY() + (height - 16) / 2, ClientModelManager.isFavorite(id, stars::containsModel) ? 16 : 0, 0, 16, 16, 256, 256));
        }
    }

    private static void removeFavorite(StarModelsCapability stars, String key) {
        if (key == null || !stars.containsModel(key)) return;
        stars.removeModel(key);
        YSMChannelClientImpl.sendToServer(C2SSetStarModelPacket.remove(key));
    }

    @Override
    public void onPress(InputWithModifiers input) {
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        String id = modelId.get();
        if (localPlayer != null && !id.isEmpty()) {
            StarModelsCapability.get(localPlayer).ifPresent(stars -> {
                boolean directory = ClientModelManager.isServerDirectoryModel(id);
                String key = ClientModelCatalog.favoriteKey(id, directory);
                if (ClientModelManager.isFavorite(id, stars::containsModel)) {
                    removeFavorite(stars, key);
                    removeFavorite(stars, ClientModelCatalog.legacyLocalFavoriteKey(id));
                    ClientModelManager.legacyBundledFavorites(id).forEach(alias -> removeFavorite(stars, alias));
                } else {
                    stars.addModel(key);
                    YSMChannelClientImpl.sendToServer(C2SSetStarModelPacket.add(key));
                }
            });
        }
    }
}
