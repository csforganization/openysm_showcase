package org.openysm.showcase;

import com.github.luben.zstd.util.Native;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;

/** Loads the optional renderer. Called only from the Fabric client entrypoint. */
public final class NativeLibLoader {
    private static final String TEMP_PREFIX = "openysm-showcase-native-";
    private static final String LAUNCHER_RUNTIME = "MOD_ANDROID_RUNTIME";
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

        String platform = currentPlatform();
        try {
            String override = System.getenv("OPENYSM_SHOWCASE_CORE_LIB");
            if (override == null || override.isBlank()) {
                loadPackagedLibrary(platform, System.mapLibraryName("openysm-showcase-core"), System::load);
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

    /** The model codec needs Bionic even when the geometry renderer is set to Java. */
    public static void initAndroidCodec() {
        if (!isOnAndroid()) return;
        try {
            synchronized (Native.class) {
                if (Native.isLoaded()) return;
                if (System.getProperty("ZstdNativePath") != null) {
                    Native.load();
                    return;
                }
                loadPackagedLibrary(currentPlatform(), "libzstd-jni-1.6.0-1.so", path -> {
                    // Have zstd-jni load its own native library in its defining classloader.
                    System.setProperty("ZstdNativePath", path);
                    try {
                        Native.load();
                    } finally {
                        System.clearProperty("ZstdNativePath");
                    }
                });
            }
            OpenYsmShowcase.LOGGER.info("OpenYSM Zstandard: Android ({})", currentPlatform());
        } catch (IOException | RuntimeException | LinkageError e) {
            OpenYsmShowcase.LOGGER.warn("OpenYSM could not load Android Zstandard", e);
        }
    }

    private static String currentPlatform() {
        return platform(RuntimeOs.NAME, System.getProperty("os.arch", ""));
    }

    private static void loadPackagedLibrary(String platform, String name, java.util.function.Consumer<String> load) throws IOException {
        if (platform == null) throw new IOException("Unsupported OS/JVM architecture");
        String launcherRuntime = isOnAndroid() ? System.getenv(LAUNCHER_RUNTIME) : null;
        if (launcherRuntime == null || launcherRuntime.isBlank()) {
            load.accept(extractLibrary(platform, name, null));
            return;
        }

        try {
            Path directory = Path.of(launcherRuntime);
            if (!directory.isAbsolute()) throw new IOException(LAUNCHER_RUNTIME + " must be an absolute path");
            load.accept(extractLibrary(platform, name, directory));
        } catch (IOException | RuntimeException | UnsatisfiedLinkError launcherFailure) {
            OpenYsmShowcase.LOGGER.debug("OpenYSM: falling back from {} to the JVM cache", LAUNCHER_RUNTIME, launcherFailure);
            try {
                load.accept(extractLibrary(platform, name, null));
            } catch (IOException | RuntimeException | UnsatisfiedLinkError cacheFailure) {
                cacheFailure.addSuppressed(launcherFailure);
                throw cacheFailure;
            }
        }
    }

    private static String extractLibrary(String platform, String name, Path directory) throws IOException {
        String resource = "/natives/" + OpenYsmShowcase.MOD_ID + "/" + platform + "/" + name;
        try (InputStream stream = NativeLibLoader.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("No packaged " + name + " for " + platform);
            // Each process gets its own file in the launcher runtime or JVM cache.
            Path folder = (directory == null ? Files.createTempDirectory(TEMP_PREFIX)
                    : Files.createTempDirectory(directory, TEMP_PREFIX)).toAbsolutePath();
            folder.toFile().deleteOnExit();
            Path library = folder.resolve(name);
            library.toFile().deleteOnExit();
            Files.copy(stream, library);
            return library.toString();
        }
    }

    private static final class RuntimeOs {
        private static final String NAME = detectRuntimeOs();
    }

    private static String detectRuntimeOs() {
        String os = System.getProperty("os.name", "");
        if (androidReported(os, System.getProperty("os.version", ""), System.getenv(LAUNCHER_RUNTIME))) return "android";
        if (os.toLowerCase(Locale.ROOT).startsWith("linux") && androidRuntimeMapped()) return "android";
        return os;
    }

    static boolean androidReported(String osName, String osVersion, String launcherRuntime) {
        String os = osName.toLowerCase(Locale.ROOT);
        return os.startsWith("android") || (os.startsWith("linux")
                && (osVersion.toLowerCase(Locale.ROOT).startsWith("android")
                || launcherRuntime != null && !launcherRuntime.isBlank()));
    }

    private static boolean androidRuntimeMapped() {
        // Mobile OpenJDK reports Linux. Its mapped Bionic libc also identifies clients without launcher hints.
        try (Stream<String> maps = Files.lines(Path.of("/proc/self/maps"), StandardCharsets.ISO_8859_1)) {
            return maps.anyMatch(line -> line.endsWith("/libc.so") && (line.contains("/bionic/")
                    || line.endsWith("/system/lib64/libc.so") || line.endsWith("/system/lib/libc.so")));
        } catch (IOException | UncheckedIOException | SecurityException e) {
            return false;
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
        if (os.startsWith("android")) return "android-" + arch;
        if (os.startsWith("win")) return "windows-" + arch;
        if (os.startsWith("linux")) return "linux-" + arch;
        if (os.startsWith("mac") || os.startsWith("darwin")) return "macos-" + arch;
        return null;
    }

    public static boolean isLoaded() { return loaded; }
    public static boolean isOnAndroid() { return RuntimeOs.NAME.equals("android"); }
    public static String getErrorMessage() { return unavailableReason; }
    public static Component getErrorComponent() {
        return unavailableReason == null ? Component.empty()
                : Component.literal("OpenYSM: " + unavailableReason);
    }
}
