package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

public final class ServerStartupEvent {

    private ServerStartupEvent() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(ServerModelManager::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(ServerModelManager::onServerStopping);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (!OpenYsmShowcase.isAvailable()) {
                return;
            }
            if (ServerModelManager.canReuseLoadedModels()) {
                return;
            }
            ServerModelManager.loadModels(result -> {
                if (!result.isSuccess()) {
                    server.execute(() -> {
                        throw new RuntimeException("YSM Loading Failed: " + result.getErrorMessage().getString(256));
                    });
                }
            }, null);
        });
    }
}
