package org.openysm.showcase.client.input;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.util.InputUtil;
import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.client.ClientRawInputEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.internal.gui.ModernAnimationRouletteScreen;

public final class AnimationRouletteKey {

    public static final KeyMapping KEY_ROULETTE = KeyMappingFactory.createInGameNone("key.openysm_showcase.animation_roulette.desc", InputConstants.Type.KEYSYM, 90, KeyMappingFactory.YSM_CATEGORY);

    public static final KeyMapping KEY_LOCK = KeyMappingFactory.createInGameAlt("key.openysm_showcase.lock_roulette.desc", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), KeyMappingFactory.YSM_CATEGORY);

    private AnimationRouletteKey() {
    }

    public static void register() {
        if (PlatformAPI.isServer()) {
            return;
        }
        ClientRawInputEvent.KEY_PRESSED.register((client, action, event) -> {
            if (OpenYsmShowcase.isAvailable() && InputUtil.isPlayerReady() && action == 1 && InputUtil.isKeyPressed(event, KEY_ROULETTE)) {
                if (!NetworkHandler.isClientConnected() || ServerConfig.CAN_SWITCH_MODEL.get()) {
                    if (TouhouLittleMaidCompat.isMaidChatAvailable()) {
                        TouhouLittleMaidCompat.openMaidChat();
                    } else if (Minecraft.getInstance().player != null) {
                        PlayerCapability.get(Minecraft.getInstance().player).ifPresent(cap -> {
                            String modelId = cap.getModelId();
                            ModelAssembly modelAssembly = cap.getModelAssembly();
                            if (modelAssembly != null && !modelAssembly.getModelData().getModelProperties().getExtraAnimation().isEmpty()) {
                                if (Minecraft.getInstance().gui.screen() == null) {
                                    if (GeneralConfig.effectiveModernRoulette()) {
                                        Minecraft.getInstance().gui.setScreen(new ModernAnimationRouletteScreen(modelId, modelAssembly, cap));
                                    } else {
                                        Minecraft.getInstance().gui.setScreen(new AnimationRouletteScreen(modelId, modelAssembly, cap));
                                    }
                                } else if (Minecraft.getInstance().gui.screen() instanceof AnimationRouletteScreen || Minecraft.getInstance().gui.screen() instanceof ModernAnimationRouletteScreen) {
                                    Minecraft.getInstance().gui.setScreen(null);
                                }
                            }
                        });
                    }
                }
            }
            return EventResult.pass();
        });
    }
}