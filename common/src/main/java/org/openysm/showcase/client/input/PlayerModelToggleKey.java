package org.openysm.showcase.client.input;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.gui.DisclaimerScreen;
import org.openysm.showcase.client.gui.ExtraPlayerConfigScreen;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.util.InputUtil;
import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.ClientRawInputEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;

public final class PlayerModelToggleKey {

    public static final KeyMapping KEY_MAPPING = KeyMappingFactory.createInGameAlt("key.openysm_showcase.player_model.desc", InputConstants.Type.KEYSYM, 89, KeyMappingFactory.YSM_CATEGORY);

    private PlayerModelToggleKey() {
    }

    public static void register() {
        if (PlatformAPI.isServer()) {
            return;
        }
        ClientRawInputEvent.KEY_PRESSED.register((client, action, event) -> {
            onKeyInput(action, event);
            return EventResult.pass();
        });
    }

    private static void onKeyInput(int action, KeyEvent event) {
        if (InputUtil.isPlayerReady() && action == 1 && InputUtil.isKeyPressed(event, KEY_MAPPING)) {
            if (!OpenYsmShowcase.isAvailable()) {
                OpenYsmShowcase.sendUnavailableMessage();
                return;
            }
            if (NetworkHandler.isClientConnected() && !ServerConfig.CAN_SWITCH_MODEL.get() && !ShowcaseModeScreen.canManage()) {
                Minecraft.getInstance().gui.setScreen(new ExtraPlayerConfigScreen(null));
            } else if (GeneralConfig.DISCLAIMER_SHOW.get()) {
                Minecraft.getInstance().gui.setScreen(new DisclaimerScreen());
            } else {
                Minecraft.getInstance().gui.setScreen(new PlayerModelScreen());
            }
        }
    }
}