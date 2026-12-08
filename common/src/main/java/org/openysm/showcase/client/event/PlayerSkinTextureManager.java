package org.openysm.showcase.client.event;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelType;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.model.BundledModels;

/** Resolves the skin for the two bundled models with Minecraft's player UV layout. */
public final class PlayerSkinTextureManager {
    private static final Identifier STEVE_SKIN = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private static final Identifier ALEX_SKIN = Identifier.withDefaultNamespace("textures/entity/player/slim/alex.png");
    private static final String STEVE_MODEL = BundledModels.key("misc/2_steve");

    private PlayerSkinTextureManager() {}

    public static @Nullable Identifier resolve(String model, Player player) {
        if (!BundledModels.usesPlayerSkin(model) || !(player instanceof AbstractClientPlayer clientPlayer)) return null;
        boolean steve = STEVE_MODEL.equals(model);
        var skin = clientPlayer.getSkin();
        var layout = steve ? PlayerModelType.WIDE : PlayerModelType.SLIM;
        // getSkin is also the resolved skin source used by Minecraft and other skin providers.
        // Its built-in fallback is selected from the player's UUID, independently of the chosen model.
        if (skin != null && skin.model() == layout && skin.body() != null && !isDefaultBody(skin.body())) {
            return skin.body().texturePath();
        }
        return steve ? STEVE_SKIN : ALEX_SKIN;
    }

    private static boolean isDefaultBody(ClientAsset.Texture body) {
        // Minecraft's default avatars are ResourceTextures under these two model-layout directories.
        if (!(body instanceof ClientAsset.ResourceTexture resource)) return false;
        Identifier id = resource.id();
        return "minecraft".equals(id.getNamespace())
                && (id.getPath().startsWith("entity/player/slim/") || id.getPath().startsWith("entity/player/wide/"));
    }
}
