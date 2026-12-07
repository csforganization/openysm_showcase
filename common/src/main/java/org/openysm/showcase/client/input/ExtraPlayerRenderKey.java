package org.openysm.showcase.client.input;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.gui.ExtraPlayerRenderScreen;
import org.openysm.showcase.util.InputUtil;
import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.ClientRawInputEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;

public final class ExtraPlayerRenderKey {

    public static final KeyMapping KEY_MAPPING = KeyMappingFactory.createInGameAlt("key.openysm_showcase.open_extra_player_render.desc", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), KeyMappingFactory.YSM_CATEGORY);

    private ExtraPlayerRenderKey() {
    }

    public static void register() {
        if (PlatformAPI.isServer()) {
            return;
        }
        ClientRawInputEvent.KEY_PRESSED.register((client, action, event) -> {
            if (OpenYsmShowcase.isAvailable() && InputUtil.isPlayerReady() && action == 1 && InputUtil.isKeyPressed(event, KEY_MAPPING)) {
                Minecraft.getInstance().gui.setScreen(new ExtraPlayerRenderScreen());
            }
            return EventResult.pass();
        });
    }
}