package org.openysm.showcase.fabric;

import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.internal.zstd.ModelZstd;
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
        // Only consider the active nested dependency, not a different mod's copy of zstd-jni.
        FabricLoader.getInstance().getModContainer("zstdnet")
                .filter(mod -> mod.getContainedMods().stream().anyMatch(child ->
                        child.getMetadata().getId().equals("com_github_luben_zstd-jni")))
                .ifPresent(mod -> ModelZstd.enableZstdNet());
        NetworkHandler.registerPayload();
        LookPayloadRegistration.register();
        CommonEvent.register();
        initialized = true;
        OpenYsmShowcase.LOGGER.info("OpenYSM shared payloads registered");
    }
}
