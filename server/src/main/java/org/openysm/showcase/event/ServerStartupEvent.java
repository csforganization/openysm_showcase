package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;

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
            } catch (IOException | DirectoryIteratorException | SecurityException failure) {
                OpenYsmShowcase.LOGGER.error("[Showcase] Server features disabled for this session. "
                        + "Check config/openysm_showcase_server, restore this server's original files and restart.", failure);
            }
        });
    }
}
