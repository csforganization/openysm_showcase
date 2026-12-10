package org.openysm.showcase.fabric;

import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.event.CommonEvent;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.publication.LookPayloadRegistration;

/** Owns the registration shared by both outer packages, independent of Fabric entrypoint order. */
public final class ShowcaseFabricCore {
    private static boolean initialized;

    private ShowcaseFabricCore() {}

    public static synchronized void initialize() {
        if (initialized) return;
        NativeLibLoader.initAndroidCodec();
        NetworkHandler.registerPayload();
        LookPayloadRegistration.register();
        CommonEvent.register();
        initialized = true;
        OpenYsmShowcase.LOGGER.info("OpenYSM shared payloads registered");
    }
}
