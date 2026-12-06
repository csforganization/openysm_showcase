package org.openysm.showcase.client.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import dev.architectury.event.EventResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.internal.api.PlatformAPI;

public class PlayerSkinTextureManager {

    private static final Identifier STEVE_SKIN = Identifier.parse("textures/entity/player/wide/steve.png");

    private static final Identifier ALEX_SKIN = Identifier.parse("textures/entity/player/slim/alex.png");

    private static final String STEVE_TEXTURE_ID = "misc/2_steve";

    private static final String ALEX_TEXTURE_ID = "misc/1_alex";

    private PlayerSkinTextureManager() {
    }

    public static void register() {
        if (PlatformAPI.isServer()) {
            return;
        }
        SpecialPlayerRenderEvent.EVENT.register(PlayerSkinTextureManager::onRenderTexture);
    }

    private static EventResult onRenderTexture(SpecialPlayerRenderEvent event) {
        Identifier location;
        if (!OpenYsmShowcase.isAvailable()) {
            return EventResult.pass();
        }
        Player player = event.getPlayer();
        if (isDefaultSkin(event.getModelId()) && (player instanceof AbstractClientPlayer abstractClientPlayer)) {
            Minecraft minecraft = Minecraft.getInstance();
            PlayerSkin skin = minecraft.getSkinManager().createLookup(abstractClientPlayer.getGameProfile(), false).get();
            if (skin != null && skin.body() != null) {
                location = skin.body().texturePath();
            } else {
                location = getSkinTexture(event.getModelId());
            }
            event.setTextureLocation(location);
        }
        return EventResult.pass();
    }

    private static boolean isDefaultSkin(String str) {
        return str.equals(STEVE_TEXTURE_ID) || str.equals(ALEX_TEXTURE_ID);
    }

    private static Identifier getSkinTexture(String str) {
        return str.equals(STEVE_TEXTURE_ID) ? STEVE_SKIN : ALEX_SKIN;
    }
}
