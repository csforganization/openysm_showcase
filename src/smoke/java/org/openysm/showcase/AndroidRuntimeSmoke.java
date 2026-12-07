package org.openysm.showcase;

import org.openysm.showcase.resource.mxc.MxcImportSmoke;

import java.nio.file.Files;
import java.nio.file.Path;

/** Runs the packaged renderer and MXC codec on an Android OpenJDK, without a game window. */
public final class AndroidRuntimeSmoke {
    public static void main(String[] args) throws Exception {
        if (!NativeLibLoader.isOnAndroid()) throw new AssertionError("Expected Bionic Android OpenJDK");
        NativeLibLoader.initAndroidCodec();
        boolean fallback = Boolean.getBoolean("openysm.showcase.disableNative");
        NativeSmoke.main(new String[]{fallback ? "fallback" : "native"});
        MxcImportSmoke.main(new String[0]);
        Path path = Path.of(args[0]).toAbsolutePath().normalize();
        try (var maps = Files.lines(Path.of("/proc/self/maps"))) {
            if (maps.noneMatch(line -> line.contains(path + "/openysm-showcase-native-") && line.endsWith("/libzstd-jni-1.6.0-1.so"))) {
                throw new AssertionError("Expected packaged Android Zstandard in " + path);
            }
        }
        if (!fallback) {
            try (var maps = Files.lines(Path.of("/proc/self/maps"))) {
                if (maps.noneMatch(line -> line.contains(path + "/openysm-showcase-native-") && line.endsWith("/libopenysm-showcase-core.so"))) {
                    throw new AssertionError("Expected packaged Android renderer in " + path);
                }
            }
        }
        System.out.println("Android renderer and codec verified from the expected extraction path.");
    }
}
