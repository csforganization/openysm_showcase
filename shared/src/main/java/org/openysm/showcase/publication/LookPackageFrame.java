package org.openysm.showcase.publication;

import org.openysm.showcase.internal.zstd.ModelZstd;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;

/** One dictionary-free Zstandard frame with a bounded history window, for either backend. */
final class LookPackageFrame {
    private static final int WINDOW_LOG = 20;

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

    static OutputStream output(OutputStream target) throws IOException {
        return ModelZstd.output(target);
    }

    static final class Input extends java.io.FilterInputStream {
        Input(InputStream source) throws IOException {
            super(open(source));
        }

        private static InputStream open(InputStream source) throws IOException {
            byte[] header = new byte[13];
            int length = readHeader(source, header);
            var stream = new PushbackInputStream(source, header.length) {
                @Override public void close() {} // The bounded source belongs to the caller.
            };
            stream.unread(header, 0, length);
            return ModelZstd.input(stream);
        }
    }
}
