package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import dev.architectury.event.events.common.LifecycleEvent;

import java.io.IOException;

public final class CommonEvent {

    private CommonEvent() {
    }

    public static void register() {
        LifecycleEvent.SETUP.register(() -> {
            if (!OpenYsmShowcase.isAvailable()) {
                OpenYsmShowcase.LOGGER.error(OpenYsmShowcase.getErrorMessage());
                return;
            }
            TouhouMaidCompat.init();
        });
    }

    public static void registerStorageSetup(StorageBootstrap bootstrap) {
        LifecycleEvent.SETUP.register(() -> {
            if (!OpenYsmShowcase.isAvailable()) return;
            try {
                bootstrap.run();
            } catch (IOException failure) {
                throw new IllegalStateException("Could not initialize the OpenYSM model directories", failure);
            }
        });
    }

    @FunctionalInterface
    public interface StorageBootstrap {
        void run() throws IOException;
    }
}