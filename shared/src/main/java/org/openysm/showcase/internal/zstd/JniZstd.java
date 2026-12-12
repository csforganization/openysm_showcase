package org.openysm.showcase.internal.zstd;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdException;
import com.github.luben.zstd.ZstdOutputStreamNoFinalizer;
import com.github.luben.zstd.util.Native;
import org.openysm.showcase.NativeRuntime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Objects;

/** All references to optional zstd-jni classes stay behind this linkage boundary. */
public final class JniZstd implements ModelZstd.Backend {
    private static final int INPUT_BYTES = 64 * 1024;
    private static final int OUTPUT_BYTES = 32 * 1024;

    static boolean ready() {
        // ZstdNet stages its own Bionic library. Do not initialize host JNI with a glibc binary first.
        return !NativeRuntime.isOnAndroid() || Native.isLoaded();
    }

    @Override public InputStream input(InputStream source) {
        return new Input(source);
    }

    @Override public int decode(byte[] bytes, int start, int length, byte[] output, int offset) throws IOException {
        try {
            return Math.toIntExact(Zstd.decompressByteArray(output, offset, output.length - offset, bytes, start, length));
        } catch (ZstdException failure) {
            throw new IOException("Invalid Zstandard frame", failure);
        }
    }

    @Override public OutputStream output(OutputStream target) throws IOException {
        var output = new ZstdOutputStreamNoFinalizer(target);
        try {
            return output.setLevel(6).setWindowLog(20).setChecksum(true);
        } catch (IOException | RuntimeException failure) {
            try {
                output.closeWithoutClosingParentStream();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    static final class Input extends InputStream {
        private final InputStream source;
        private final ZstdDecompressCtx context;
        private final ByteBuffer input;
        private final ByteBuffer output;
        private final byte[] buffer;
        private final byte[] one = new byte[1];
        private boolean endOfInput;
        private boolean finished;

        Input(InputStream source) {
            this.source = source;
            input = ByteBuffer.allocateDirect(INPUT_BYTES);
            input.limit(0);
            output = ByteBuffer.allocateDirect(OUTPUT_BYTES);
            buffer = new byte[INPUT_BYTES];
            context = new ZstdDecompressCtx();
        }

        @Override public int read() throws IOException {
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) return 0;
            if (finished) return -1;
            output.clear().limit(Math.min(length, output.capacity()));
            while (true) {
                refill();
                int before = input.position();
                try {
                    // The direct streaming entry point is shared by Zstandard JNI versions used by ZstdNet.
                    finished = context.decompressDirectByteBufferStream(output, input);
                } catch (ZstdException e) {
                    throw new IOException("Look package: invalid Zstandard frame", e);
                }
                int count = output.position();
                if (finished && input.hasRemaining()) throw new IOException("trailing packed frame data");
                if (count != 0) {
                    output.flip().get(bytes, offset, count);
                    return count;
                }
                if (finished) return -1;
                if (input.position() == before) throw new IOException("incomplete Zstandard frame");
            }
        }

        private void refill() throws IOException {
            if (input.hasRemaining() || endOfInput) return;
            int bytes = source.read(buffer);
            if (bytes == 0) {
                int next = source.read();
                if (next >= 0) buffer[0] = (byte) next;
                bytes = next < 0 ? -1 : 1;
            }
            endOfInput = bytes < 0;
            input.clear().put(buffer, 0, Math.max(bytes, 0)).flip();
        }

        @Override public void close() {
            context.close();
        }
    }
}
