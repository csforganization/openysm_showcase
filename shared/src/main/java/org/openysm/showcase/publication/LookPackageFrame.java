package org.openysm.showcase.publication;

import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdException;
import com.github.luben.zstd.ZstdOutputStreamNoFinalizer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Objects;

/** One dictionary-free Zstandard frame with a bounded native history window. */
final class LookPackageFrame {
    private static final int LEVEL = 6;
    private static final int WINDOW_LOG = 20;
    private static final int INPUT_BYTES = 64 * 1024;
    private static final int OUTPUT_BYTES = 32 * 1024;

    /** Check the declared window before initializing a decoder, including single-segment frames. */
    private static int readHeader(InputStream source, byte[] bytes) throws IOException {
        if (source.readNBytes(bytes, 0, 5) != 5 || bytes[0] != 0x28 || bytes[1] != (byte) 0xb5
                || bytes[2] != 0x2f || bytes[3] != (byte) 0xfd || (bytes[4] & 0x1f) != 4) {
            throw LookPackage.invalid("expected a checksummed, dictionary-free Zstandard frame");
        }
        int flags = Byte.toUnsignedInt(bytes[4]);
        boolean singleSegment = (flags & 0x20) != 0;
        int length = singleSegment ? 1 << (flags >>> 6) : 1;
        if (source.readNBytes(bytes, 5, length) != length) throw LookPackage.invalid("incomplete Zstandard frame header");
        if (singleSegment) {
            long contentSize = 0;
            for (int index = 5 + length - 1; index >= 5; index--) {
                contentSize = (contentSize << 8) | Byte.toUnsignedInt(bytes[index]);
            }
            if (length == 2) contentSize += 256;
            if (Long.compareUnsigned(contentSize, 1L << WINDOW_LOG) > 0) throw LookPackage.invalid("Zstandard window exceeds 1 MiB");
        } else if (Byte.toUnsignedInt(bytes[5]) > ((WINDOW_LOG - 10) << 3)) {
            // The descriptor stores the exponent above 10, followed by a three-bit mantissa.
            throw LookPackage.invalid("Zstandard window exceeds 1 MiB");
        }
        return 5 + length;
    }

    private LookPackageFrame() {}

    static ZstdOutputStreamNoFinalizer output(OutputStream target) throws IOException {
        var output = new ZstdOutputStreamNoFinalizer(target);
        try {
            return output.setLevel(LEVEL).setWindowLog(WINDOW_LOG).setChecksum(true);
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

        Input(InputStream source) throws IOException {
            this.source = source;
            byte[] header = new byte[13]; // Four magic bytes, one descriptor and up to eight content-size bytes.
            int length = readHeader(source, header);
            input = ByteBuffer.allocateDirect(INPUT_BYTES);
            input.put(header, 0, length).flip();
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
                if (finished && input.hasRemaining()) throw LookPackage.invalid("trailing packed frame data");
                if (count != 0) {
                    output.flip().get(bytes, offset, count);
                    return count;
                }
                if (finished) return -1;
                if (input.position() == before) throw LookPackage.invalid("incomplete Zstandard frame");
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
