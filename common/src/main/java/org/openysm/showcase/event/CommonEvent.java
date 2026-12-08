package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.model.ModelStoragePaths;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import dev.architectury.event.events.common.LifecycleEvent;

import java.io.IOException;

public final class CommonEvent {

    private CommonEvent() {
    }

    public static Object nativeInit() {
        try {
            ServerModelManager.bootstrapSources();
            if (!PlatformAPI.isServer()) ModelStoragePaths.migrateClient();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return null;
    }

    public static void register() {
        if (OpenYsmShowcase.isAvailable()) {
            NetworkHandler.init();
        }
        LifecycleEvent.SETUP.register(() -> {
            if (!OpenYsmShowcase.isAvailable()) {
                OpenYsmShowcase.LOGGER.error(OpenYsmShowcase.getErrorMessage());
                return;
            }
            TouhouMaidCompat.init();
            nativeInit();
        });
    }
}