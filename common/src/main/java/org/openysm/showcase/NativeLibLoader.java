package org.openysm.showcase;

import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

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

        String platform = platform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
        try {
            String override = System.getenv("OPENYSM_SHOWCASE_CORE_LIB");
            Path library = override == null || override.isBlank()
                    ? extractPackagedLibrary(platform)
                    : Path.of(override).toAbsolutePath().normalize();
            System.load(library.toString());
            if (nativeAbiVersion() != 2) throw new UnsatisfiedLinkError("Incompatible OpenYSM Showcase renderer ABI");
            loaded = true;
            unavailableReason = null;
            OpenYsmShowcase.LOGGER.info("OpenYSM renderer: openysm.cpp SIMD ({})", platform);
        } catch (IOException | RuntimeException | LinkageError e) {
            unavailableReason = e.getMessage() == null ? e.toString() : e.getMessage();
            OpenYsmShowcase.LOGGER.warn("OpenYSM renderer: Java ({})", unavailableReason);
        }
    }

    private static Path extractPackagedLibrary(String platform) throws IOException {
        if (platform == null) throw new IOException("Unsupported OS/JVM architecture");
        String name = System.mapLibraryName("openysm-showcase-core");
        String resource = "/natives/" + OpenYsmShowcase.MOD_ID + "/" + platform + "/" + name;
        try (InputStream stream = NativeLibLoader.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("No packaged library for " + platform);
            // A per-process directory avoids replacing a library another game has loaded.
            Path folder = Files.createTempDirectory("openysm-showcase-native-").toAbsolutePath();
            folder.toFile().deleteOnExit();
            Path library = folder.resolve(name);
            library.toFile().deleteOnExit();
            Files.copy(stream, library);
            return library;
        }
    }

    static String platform(String osName, String archName) {
        String os = osName.toLowerCase(Locale.ROOT);
        String arch = switch (archName.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x64";
            case "aarch64", "arm64" -> "arm64";
            default -> null;
        };
        if (arch == null) return null;
        if (os.startsWith("win")) return "windows-" + arch;
        if (os.startsWith("linux")) return "linux-" + arch;
        if (os.startsWith("mac") || os.startsWith("darwin")) return "macos-" + arch;
        return null;
    }

    public static boolean isLoaded() { return loaded; }
    public static boolean isOnAndroid() { return false; }
    public static String getErrorMessage() { return unavailableReason; }
    public static Component getErrorComponent() {
        return unavailableReason == null ? Component.empty()
                : Component.literal("OpenYSM: " + unavailableReason);
    }
}
