package org.openysm.showcase.internal.zstd;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Process-wide selection for LOOK and MXC. The private YSM codec is independent. */
public final class ModelZstd {
    private static final System.Logger LOG = System.getLogger(ModelZstd.class.getName());
    private static boolean zstdNet;
    private static ServerProvider server;
    private static Backend selected;

    private ModelZstd() {}

    /** Only JDK types cross the boundary between the host and the private server class loader. */
    public interface Backend {
        OutputStream output(OutputStream target) throws IOException;
        InputStream input(InputStream source);
        int decode(byte[] data, int start, int length, byte[] target, int offset) throws IOException;
    }

    @FunctionalInterface
    public interface ServerProvider {
        Backend open() throws IOException, ReflectiveOperationException;
    }

    public static synchronized void enableZstdNet() {
        zstdNet = true;
    }

    public static synchronized void enableServer(ServerProvider provider) {
        server = provider;
    }

    // Open once, lazily: Android's ZstdNet loader may not have staged its Bionic binary at startup.
    static synchronized Backend backend() {
        if (selected != null) return selected;
        if (zstdNet) {
            try {
                if (!JniZstd.ready()) return null;
                selected = probe(new JniZstd());
                LOG.log(System.Logger.Level.INFO, "Showcase Zstandard: ZstdNet JNI");
                return selected;
            } catch (LinkageError | RuntimeException | IOException failure) {
                zstdNet = false;
                LOG.log(System.Logger.Level.WARNING, "Showcase Zstandard: ZstdNet JNI unavailable", failure);
            }
        }
        if (server != null) {
            try {
                selected = probe(server.open());
                LOG.log(System.Logger.Level.INFO, "Showcase Zstandard: private server JNI");
            } catch (LinkageError | RuntimeException | ReflectiveOperationException | IOException failure) {
                LOG.log(System.Logger.Level.WARNING, "Showcase Zstandard: private server JNI unavailable; using Java", failure);
            } finally {
                server = null;
            }
        }
        return selected;
    }

    /** Check all used entry points before consuming any caller bytes. */
    private static Backend probe(Backend backend) throws IOException {
        var encoded = new ByteArrayOutputStream();
        try (var out = backend.output(encoded)) {
            out.write(42);
        }
        byte[] data = encoded.toByteArray();
        try (var in = backend.input(new ByteArrayInputStream(data))) {
            if (in.read() != 42 || in.read() != -1) throw new IOException("Zstandard stream self-test failed");
        }
        byte[] result = new byte[1];
        if (backend.decode(data, 0, data.length, result, 0) != 1 || result[0] != 42) {
            throw new IOException("Zstandard array self-test failed");
        }
        return backend;
    }

    private static synchronized void disable(Backend failed, Throwable failure) {
        if (selected != failed) return;
        zstdNet = false;
        selected = null;
        LOG.log(System.Logger.Level.WARNING, "Showcase Zstandard: disabling failed JNI backend", failure);
    }

    public static OutputStream output(OutputStream target) throws IOException {
        for (Backend codec; (codec = backend()) != null;) {
            try {
                return codec.output(target);
            } catch (LinkageError | RuntimeException | IOException failure) {
                disable(codec, failure);
            }
        }
        return new ZstdOutputStream(target);
    }

    public static InputStream input(InputStream source) throws IOException {
        for (Backend codec; (codec = backend()) != null;) {
            try {
                return codec.input(source);
            } catch (LinkageError | RuntimeException failure) {
                disable(codec, failure);
            }
        }
        return new ZstdInputStream(source, true);
    }

    /** Decode independent MXC frames into the caller's pre-budgeted buffer. */
    public static final class Decoder {
        private ZstdDecompressor javaDecoder;

        public int decode(byte[] data, int start, int length, byte[] target, int offset) throws IOException {
            for (Backend codec; (codec = backend()) != null;) {
                try {
                    return codec.decode(data, start, length, target, offset);
                } catch (LinkageError failure) {
                    disable(codec, failure);
                }
            }
            if (javaDecoder == null) javaDecoder = new ZstdDecompressor();
            try {
                return javaDecoder.decompress(data, start, length, target, offset, target.length - offset);
            } catch (RuntimeException failure) {
                throw new IOException("Invalid Zstandard stream", failure);
            }
        }
    }
}
