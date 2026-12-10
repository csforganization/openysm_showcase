package org.openysm.showcase;

import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Path;

/** Loads the optional renderer. Called only from the Fabric client entrypoint. */
public final class NativeLibLoader {
    private static boolean attempted;
    private static volatile boolean loaded;
    private static volatile String unavailableReason = "Not loaded on this side";

    private static native int nativeAbiVersion();

    private NativeLibLoader() {}

    public static synchronized void init() {
        if (attempted) return;
        attempted = true;
        if (Boolean.getBoolean("openysm.showcase.disableNative")) {
            unavailableReason = "Disabled by JVM option";
            OpenYsmShowcase.LOGGER.info("OpenYSM renderer: Java ({})", unavailableReason);
            return;
        }

        String platform = NativeRuntime.currentPlatform();
        try {
            String override = System.getenv("OPENYSM_SHOWCASE_CORE_LIB");
            if (override == null || override.isBlank()) {
                NativeRuntime.loadPackagedLibrary(platform, System.mapLibraryName("openysm-showcase-core"), System::load);
            } else {
                System.load(Path.of(override).toAbsolutePath().normalize().toString());
            }
            if (nativeAbiVersion() != 3) throw new UnsatisfiedLinkError("Incompatible OpenYSM Showcase renderer ABI");
            loaded = true;
            unavailableReason = null;
            OpenYsmShowcase.LOGGER.info("OpenYSM renderer: openysm.cpp SIMD ({})", platform);
        } catch (IOException | RuntimeException | LinkageError e) {
            unavailableReason = e.getMessage() == null ? e.toString() : e.getMessage();
            OpenYsmShowcase.LOGGER.warn("OpenYSM renderer: Java ({})", unavailableReason);
        }
    }

    public static boolean isLoaded() { return loaded; }
    public static String getErrorMessage() { return unavailableReason; }
    public static Component getErrorComponent() {
        return unavailableReason == null ? Component.empty()
                : Component.literal("OpenYSM: " + unavailableReason);
    }
}
