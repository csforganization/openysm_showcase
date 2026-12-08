package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import java.io.IOException;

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
            try {
                ServerModelManager.startHosting();
            } catch (IOException failure) {
                throw new IllegalStateException("Could not initialize the OpenYSM served model catalog", failure);
            }
        });
    }
}
