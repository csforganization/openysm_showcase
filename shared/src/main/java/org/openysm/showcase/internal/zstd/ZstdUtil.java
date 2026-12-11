package org.openysm.showcase.internal.zstd;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static sun.misc.Unsafe.ARRAY_BYTE_BASE_OFFSET;

public final class ZstdUtil {

    private ZstdUtil() {}

    public static final class OutputLimitException extends MalformedInputException {
        private OutputLimitException() {
            super(0, "Zstd output exceeds limit");
        }
    }

    public static byte[] compress(byte[] input, int level) {
        return compress(input, 0, input.length, level);
    }

    public static byte[] compress(byte[] input, int inputOffset, int inputLength, int level) {
        if (level < 3 || level > 4) {
            level = 3;
        }
        CompressionParameters parameters = CompressionParameters.compute(level, -1);
        ZstdCompressor compressor = new ZstdCompressor();
        byte[] buffer = new byte[compressor.maxCompressedLength(inputLength)];
        long inputAddress = ARRAY_BYTE_BASE_OFFSET + inputOffset;
        long inputLimit = inputAddress + inputLength;
        long outputAddress = ARRAY_BYTE_BASE_OFFSET;
        long outputLimit = outputAddress + buffer.length;

        long output = outputAddress;
        output += ZstdFrameCompressor.writeMagic(buffer, output, outputLimit);
        output += ZstdFrameCompressor.writeFrameHeader(buffer, output, outputLimit, inputLength, parameters.getWindowSize());
        output += ZstdFrameCompressor.compressFrame(input, inputAddress, inputLimit, buffer, output, outputLimit, parameters);
//        output += ZstdFrameCompressor.writeChecksum(buffer, output, outputLimit, input, inputAddress, inputLimit);

        int compressedSize = (int) (output - outputAddress);
        if (compressedSize == buffer.length) {
            return buffer;
        }
        byte[] result = new byte[compressedSize];
        System.arraycopy(buffer, 0, result, 0, compressedSize);
        return result;
    }

    public static byte[] decompress(byte[] input) {
        return decompress(input, 0, input.length);
    }

    public static byte[] decompress(byte[] input, int offset, int length) {
        return decompress(input, offset, length, Integer.MAX_VALUE - 8);
    }

    public static byte[] decompress(byte[] input, int offset, int length, int maxOutputBytes) {
        java.util.Objects.checkFromIndexSize(offset, length, input.length);
        if (maxOutputBytes <= 0) throw new IllegalArgumentException("Invalid Zstd output limit");
        ZstdDecompressor decompressor = new ZstdDecompressor();
        long size = decompressor.getDecompressedSize(input, offset, length);
        if (size >= 0) {
            if (size > maxOutputBytes) throw new OutputLimitException();
            byte[] output = new byte[(int) size];
            if (decompressor.decompress(input, offset, length, output, 0, output.length) != output.length) {
                throw new MalformedInputException(0, "Zstd output does not match frame length");
            }
            return output;
        }
        try (ZstdInputStream in = new ZstdInputStream(new ByteArrayInputStream(input, offset, length))) {
            byte[] buf = new byte[Math.min(64 * 1024, maxOutputBytes)];
            TrimmableByteArrayOutputStream baos = new TrimmableByteArrayOutputStream(buf.length);
            int read;
            while ((read = in.read(buf, 0, (int) Math.min(buf.length, 1L + maxOutputBytes - baos.size()))) != -1) {
                baos.appendBounded(buf, read, maxOutputBytes);
            }
            return baos.toTrimmedArray();
        } catch (IOException e) {
            throw new MalformedInputException(0, e.getMessage());
        }
    }

    private static final class TrimmableByteArrayOutputStream extends ByteArrayOutputStream {
        TrimmableByteArrayOutputStream(int size) {
            super(size);
        }

        void appendBounded(byte[] bytes, int length, int maxOutputBytes) {
            if (length > maxOutputBytes - count) throw new OutputLimitException();
            int required = count + length;
            if (required > buf.length) {
                int capacity = (int) Math.min(maxOutputBytes, Math.max(required, 2L * buf.length));
                buf = Arrays.copyOf(buf, capacity);
            }
            write(bytes, 0, length);
        }

        byte[] toTrimmedArray() {
            if (count == buf.length) {
                return buf;
            }
            return Arrays.copyOf(buf, count);
        }
    }
}
