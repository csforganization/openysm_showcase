package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import dev.architectury.event.events.common.LifecycleEvent;

import java.io.IOException;

public final class CommonEvent {

    private CommonEvent() {
    }

    public static void register() {
        LifecycleEvent.SETUP.register(TouhouMaidCompat::init);
    }

    // True in a dedicated server process. In a client JVM an unsafe path also prevents an
    // integrated host from exposing private data before the user repairs the installation.
    private static volatile boolean storageReady = true;

    public static boolean storageReady() {
        return storageReady;
    }

    /** Check paths before registering client receivers, renderers or callbacks that may write them. */
    public static boolean prepareClientStorage(StorageBootstrap bootstrap) {
        if (!storageReady) return false;
        try {
            bootstrap.run();
            return true;
        } catch (IOException | SecurityException failure) {
            storageReady = false;
            OpenYsmShowcase.LOGGER.error("[Showcase] Client features disabled for this session. "
                    + "Check config/openysm_showcase_client for inaccessible files or unexpected links and restart.", failure);
            return false;
        }
    }

    @FunctionalInterface
    public interface StorageBootstrap {
        void run() throws IOException;
    }
}