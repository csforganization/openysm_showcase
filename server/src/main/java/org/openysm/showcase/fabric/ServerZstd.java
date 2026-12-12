package org.openysm.showcase.fabric;

import org.openysm.showcase.internal.zstd.ModelZstd;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipInputStream;

/** The standalone server codec is a private resource, never a Fabric dependency or a host class. */
public final class ServerZstd extends ClassLoader {
    private static final String ARCHIVE = "/META-INF/openysm-showcase/zstd-jni-1.6.0-1.jar";
    private static final String BRIDGE = "org.openysm.showcase.internal.zstd.JniZstd";
    private final Map<String, byte[]> entries = new HashMap<>();

    private ServerZstd() throws IOException {
        // No delegation to the game class path: even a failed host JNI initializer must stay isolated.
        super(ClassLoader.getPlatformClassLoader());
        var resource = ServerZstd.class.getResourceAsStream(ARCHIVE);
        if (resource == null) throw new IOException("Missing private server codec");
        try (var jar = new ZipInputStream(resource)) {
            for (var entry = jar.getNextEntry(); entry != null; entry = jar.getNextEntry()) {
                if (!entry.isDirectory()) entries.put(entry.getName(), jar.readAllBytes());
            }
        }
    }

    public static ModelZstd.Backend open() throws IOException, ReflectiveOperationException {
        return new ServerZstd().loadClass(BRIDGE).asSubclass(ModelZstd.Backend.class).getConstructor().newInstance();
    }

    @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (name.equals(ModelZstd.Backend.class.getName())) return ModelZstd.Backend.class;
        String path = name.replace('.', '/') + ".class";
        byte[] bytes;
        if (name.equals(BRIDGE) || name.startsWith(BRIDGE + "$")) {
            try (var stream = ModelZstd.class.getResourceAsStream("/" + path)) {
                if (stream == null) throw new ClassNotFoundException(name);
                bytes = stream.readAllBytes();
            } catch (IOException failure) {
                throw new ClassNotFoundException(name, failure);
            }
        } else {
            bytes = entries.get(path);
            if (bytes == null) throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }

    @Override public InputStream getResourceAsStream(String name) {
        byte[] bytes = entries.get(name);
        return bytes == null ? super.getResourceAsStream(name) : new ByteArrayInputStream(bytes);
    }
}
