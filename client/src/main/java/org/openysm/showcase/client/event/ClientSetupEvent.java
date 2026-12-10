package org.openysm.showcase.client.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.animation.AnimationRegister;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.client.input.DebugAnimationKey;
import org.openysm.showcase.client.input.ExtraAnimationKey;
import org.openysm.showcase.client.input.ExtraPlayerRenderKey;
import org.openysm.showcase.client.input.PlayerModelToggleKey;
import dev.architectury.registry.client.keymappings.KeyMappingRegistry;
import net.minecraft.client.KeyMapping;

public final class ClientSetupEvent {

    private ClientSetupEvent() {
    }

    public static void register() {
        registerKeyMappings();
        if (OpenYsmShowcase.isAvailable()) {
            AnimationRegister.registerAnimationState();
        }
    }

    private static void registerKeyMappings() {
        KeyMappingRegistry.register(PlayerModelToggleKey.KEY_MAPPING);
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        KeyMappingRegistry.register(AnimationRouletteKey.KEY_ROULETTE);
        KeyMappingRegistry.register(AnimationRouletteKey.KEY_LOCK);
        KeyMappingRegistry.register(DebugAnimationKey.KEY_MAPPING);
        KeyMappingRegistry.register(ExtraPlayerRenderKey.KEY_MAPPING);
        for (KeyMapping mapping : ExtraAnimationKey.getKeyMappings()) {
            KeyMappingRegistry.register(mapping);
        }
    }
}
