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
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.client.KeyMappingFactory;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.gui.ModernAnimationRouletteScreen;

import static org.lwjgl.glfw.GLFW.GLFW_PRESS;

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
            if (!OpenYsmShowcase.isAvailable() || action != GLFW_PRESS || !InputUtil.isPlayerReady()
                    || !InputUtil.isKeyPressed(event, KEY_ROULETTE)) return EventResult.pass();
            if (MaidRoulette.openAimed(client)) return EventResult.interruptFalse();
            if (!NetworkHandler.isClientConnected() || ServerConfig.CAN_SWITCH_MODEL.get()) {
                if (TouhouLittleMaidCompat.isMaidChatAvailable()) {
                    TouhouLittleMaidCompat.openMaidChat();
                } else if (client.player != null) {
                    PlayerCapability.get(client.player).ifPresent(cap -> {
                        String modelId = cap.getModelId();
                        ModelAssembly modelAssembly = cap.getModelAssembly();
                        if (modelAssembly != null && !modelAssembly.getModelData().getModelProperties().getExtraAnimation().isEmpty()) {
                            client.gui.setScreen(GeneralConfig.effectiveModernRoulette()
                                    ? new ModernAnimationRouletteScreen(modelId, modelAssembly, cap)
                                    : new AnimationRouletteScreen(modelId, modelAssembly, cap));
                        }
                    });
                }
            }
            return EventResult.pass();
        });
    }
}