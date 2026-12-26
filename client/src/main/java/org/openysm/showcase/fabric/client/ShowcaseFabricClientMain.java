package org.openysm.showcase.fabric.client;

import net.fabricmc.api.ModInitializer;
import net.neoforged.fml.config.ModConfig;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.event.AnimationLockEvent;
import org.openysm.showcase.client.event.ClientCommandRegistry;
import org.openysm.showcase.client.event.ClientPlayerCloneEvent;
import org.openysm.showcase.client.event.ClientPlayerJoinNotification;
import org.openysm.showcase.client.event.ClientSetupEvent;
import org.openysm.showcase.client.event.ClientTickEvent;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.client.input.DebugAnimationKey;
import org.openysm.showcase.client.input.ExtraAnimationKey;
import org.openysm.showcase.client.input.ExtraPlayerRenderKey;
import org.openysm.showcase.client.input.InputStateKey;
import org.openysm.showcase.client.input.PlayerModelToggleKey;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.ModSoundEvents;
import org.openysm.showcase.event.CommonEvent;
import org.openysm.showcase.event.EntityJoinCallbackEvent;
import org.openysm.showcase.fabric.ShowcaseFabricCore;
import org.openysm.showcase.fabric.ShowcaseFabricIds;
import org.openysm.showcase.internal.api.config.ConfigRegistration;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.model.ModelStoragePaths;

/** Owns client configuration and registration without loading the OpenYSM server entrypoint. */
public final class ShowcaseFabricClientMain implements ModInitializer {
    @Override
    public void onInitialize() {
        register(ShowcaseFabricIds.CLIENT);
    }

    public static void register(String ownerId) {
        ConfigRegistration.register(ownerId, ModConfig.Type.CLIENT, GeneralConfig.buildSpec(),
                OpenYsmShowcase.CLIENT_CONFIG_ID + "-client.toml");
        ShowcaseFabricCore.initialize();
        if (!CommonEvent.prepareClientStorage(ModelStoragePaths::bootstrapClient)) return;
        ModSoundEvents.register();
        YSMChannelClientImpl.registerReceiver();
        ClientCommandRegistry.registerClient();
        EntityJoinCallbackEvent.register();
        ClientSetupEvent.register();
        ClientTickEvent.register();
        ClientPlayerJoinNotification.register();
        ClientPlayerCloneEvent.register();
        AnimationLockEvent.register();
        RendererManager.register();
        PlayerModelToggleKey.register();
        AnimationRouletteKey.register();
        DebugAnimationKey.register();
        ExtraPlayerRenderKey.register();
        ExtraAnimationKey.register();
        InputStateKey.register();
    }
}
