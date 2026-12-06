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
        private final ByteBuffer input = ByteBuffer.allocate(INPUT_BYTES);
        private final byte[] one = new byte[1];
        private boolean endOfInput;
        private boolean finished;

        Input(InputStream source) throws IOException {
            this.source = source;
            byte[] bytes = input.array();
            if (source.readNBytes(bytes, 0, 5) != 5 || bytes[0] != 0x28 || bytes[1] != (byte) 0xb5
                    || bytes[2] != 0x2f || bytes[3] != (byte) 0xfd || (bytes[4] & 0x1f) != 4) {
                throw LookPackage.invalid("expected a checksummed, dictionary-free Zstandard frame");
            }
            input.limit(5);
            var created = new ZstdDecompressCtx();
            try {
                context = created.setLongMax(WINDOW_LOG);
            } catch (RuntimeException failure) {
                created.close();
                throw failure;
            }
        }

        @Override public int read() throws IOException {
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) return 0;
            if (finished) return -1;
            ByteBuffer output = ByteBuffer.wrap(bytes, offset, length);
            while (true) {
                refill();
                int before = input.position();
                try {
                    finished = context.decompressByteBufferStream(output, input);
                } catch (ZstdException e) {
                    throw new IOException("Look package: invalid Zstandard frame", e);
                }
                int count = output.position() - offset;
                if (finished) {
                    if (input.hasRemaining()) throw LookPackage.invalid("trailing packed frame data");
                    return count == 0 ? -1 : count;
                }
                if (count != 0) return count;
                if (input.position() == before) throw LookPackage.invalid("incomplete Zstandard frame");
            }
        }

        private void refill() throws IOException {
            if (input.hasRemaining() || endOfInput) return;
            int bytes = source.read(input.array());
            if (bytes == 0) {
                int next = source.read();
                if (next >= 0) input.array()[0] = (byte) next;
                bytes = next < 0 ? -1 : 1;
            }
            endOfInput = bytes < 0;
            input.position(0).limit(Math.max(bytes, 0));
        }

        @Override public void close() {
            context.close();
        }
    }
}
