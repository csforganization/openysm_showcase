package org.openysm.showcase.event;

import org.openysm.showcase.client.event.*;
import org.openysm.showcase.client.input.*;
import org.openysm.showcase.client.renderer.RendererManager;
public final class YsmEventBootstrap {

    private YsmEventBootstrap() {
    }

    public static void registerServerLifecycle() {
        ServerStartupEvent.register();
        EnterServerEvent.register();
        PlayerLogoutEvent.register();
    }

    public static void registerServerGameplay() {
        CommandRegistry.registerServer();
        CapabilityEvent.register();
    }

    public static void registerClient() {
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
