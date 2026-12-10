package org.openysm.showcase.model;

import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;

/** Materializes one bounded 7z archive so ordinary folder import can read the model tree. */
public final class SevenZipModelSource implements AutoCloseable {
    private static final int MAX_ENTRIES = 16_384;
    private static final int MAX_DIRECTORY_DEPTH = 64;
    private static final long MAX_EXPANDED_BYTES = 512L << 20;
    private static final int MAX_DECODER_KIB = 128 << 10;
    private static final int SIGNATURE_BYTES = 32;
    private static final int MAX_HEADER_BYTES = 16 << 20;
    private static final int HEADER = 0x01;
    private static final int PACK_INFO = 0x06;
    private static final int UNPACK_INFO = 0x07;
    private static final int SIZE = 0x09;
    private static final int CRC = 0x0a;
    private static final int FOLDER = 0x0b;
    private static final int CODER_UNPACK_SIZE = 0x0c;
    private static final int ENCODED_HEADER = 0x17;
    private static final int END = 0;
    private final Path root;

    private SevenZipModelSource(Path root) {
        this.root = root;
    }

    public static SevenZipModelSource open(Path archive) throws IOException {
        var source = new SevenZipModelSource(Files.createTempDirectory("openysm-showcase-7z-").toRealPath());
        try {
            source.extract(archive);
            return source;
        } catch (IOException | RuntimeException failure) {
            try {
                source.close();
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    public Path root() {
        return root;
    }

    private void extract(Path archive) throws IOException {
        byte[] buffer = new byte[64 << 10];
        long remaining = MAX_EXPANDED_BYTES;
        int entries = 0;
        try (FileChannel input = FileChannel.open(archive, StandardOpenOption.READ);
             SevenZFile reader = openArchive(input, archive.getFileName().toString())) {
            for (var entry = reader.getNextEntry(); entry != null; entry = reader.getNextEntry()) {
                if (++entries > MAX_ENTRIES) throw new IOException("Too many model archive members");
                if (entry.isAntiItem()) continue;
                Path target = member(entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                long size = entry.getSize();
                if (size < 0 || size > remaining) throw new IOException("Expanded model archive exceeds its limit");
                remaining -= size;
                Files.createDirectories(target.getParent());
                try (var output = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    while (size > 0) {
                        int count = reader.read(buffer, 0, (int) Math.min(size, buffer.length));
                        if (count <= 0) throw new EOFException("Truncated model archive member");
                        output.write(buffer, 0, count);
                        size -= count;
                    }
                    if (reader.read() != -1) throw new IOException("Model archive member length differs from its header");
                }
            }
        }
    }

    private static SevenZFile openArchive(FileChannel input, String name) throws IOException {
        // Commons Compress allocates the stored and expanded header before its decoder limits apply.
        ByteBuffer signature = readExactly(input, SIGNATURE_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        if (!SevenZFile.matches(signature.array(), signature.remaining())) throw new IOException("Expected a 7z archive");
        long offset = signature.getLong(12);
        long size = signature.getLong(20);
        if (offset < 0 || size < 1 || size > MAX_HEADER_BYTES || offset > input.size() - SIGNATURE_BYTES - size) {
            throw new IOException("Invalid or oversized model archive header");
        }
        input.position(SIGNATURE_BYTES + offset);
        int kind = readExactly(input, 1).get() & 0xff;
        if (kind == ENCODED_HEADER) {
            requireBoundedEncodedHeader(readExactly(input, (int) size - 1));
        } else if (kind != HEADER) {
            throw new IOException("Unknown model archive header");
        }
        input.position(0);
        return SevenZFile.builder().setSeekableByteChannel(input).setDefaultName(name)
                .setMaxMemoryLimitKiB(MAX_DECODER_KIB).get();
    }

    private static ByteBuffer readExactly(FileChannel input, int bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(bytes);
        while (buffer.hasRemaining()) {
            if (input.read(buffer) < 0) throw new EOFException("Truncated model archive header");
        }
        return buffer.flip();
    }

    /** Preflight the single decoded header stream. Commons Compress owns decoding and CRC checks. */
    private static void requireBoundedEncodedHeader(ByteBuffer data) throws IOException {
        try {
            if (unsignedByte(data) != PACK_INFO) throw new IOException("Missing model header pack info");
            unsignedSize(data); // Packed header offset
            if (unsignedSize(data) != 1 || unsignedByte(data) != SIZE) throw new IOException("Unsupported model header streams");
            if (unsignedSize(data) > MAX_HEADER_BYTES) throw new IOException("Compressed model header exceeds its limit");
            int field = unsignedByte(data);
            if (field == CRC) {
                int allDefined = unsignedByte(data);
                if (allDefined != 0 || (unsignedByte(data) & 0x80) != 0) data.getInt();
                field = unsignedByte(data);
            }
            if (field != END || unsignedByte(data) != UNPACK_INFO || unsignedByte(data) != FOLDER
                    || unsignedSize(data) != 1 || unsignedByte(data) != 0) {
                throw new IOException("Unsupported model header folder");
            }
            long coders = unsignedSize(data);
            if (coders < 1 || coders > 8) throw new IOException("Unsupported model header coder count");
            for (int i = 0; i < coders; i++) {
                int flags = unsignedByte(data);
                skipHeaderBytes(data, flags & 0x0f);
                if ((flags & 0x10) != 0 && (unsignedSize(data) != 1 || unsignedSize(data) != 1)) {
                    throw new IOException("Unsupported model header coder streams");
                }
                if ((flags & 0x20) != 0) skipHeaderBytes(data, unsignedSize(data));
                if ((flags & 0xc0) != 0) throw new IOException("Unsupported model header coder flags");
            }
            for (int i = 1; i < coders; i++) {
                unsignedSize(data); // Input binding
                unsignedSize(data); // Output binding
            }
            if (unsignedByte(data) != CODER_UNPACK_SIZE) throw new IOException("Missing expanded model header size");
            for (int i = 0; i < coders; i++) {
                if (unsignedSize(data) > MAX_HEADER_BYTES) throw new IOException("Expanded model header exceeds its limit");
            }
        } catch (java.nio.BufferUnderflowException e) {
            throw new EOFException("Truncated encoded model archive header");
        }
    }

    private static void skipHeaderBytes(ByteBuffer data, long size) throws IOException {
        if (size > data.remaining()) throw new EOFException("Truncated model archive header field");
        data.position(data.position() + (int) size);
    }

    private static int unsignedByte(ByteBuffer data) {
        return data.get() & 0xff;
    }

    private static long unsignedSize(ByteBuffer data) throws IOException {
        int first = unsignedByte(data);
        long value = 0;
        int mask = 0x80;
        for (int shift = 0; shift < Long.SIZE; shift += Byte.SIZE) {
            if ((first & mask) == 0) return value | ((long) (first & (mask - 1)) << shift);
            value |= (long) unsignedByte(data) << shift;
            mask >>>= 1;
        }
        if (value < 0) throw new IOException("Invalid model archive length");
        return value;
    }

    private Path member(String name) throws IOException {
        if (name == null || name.isBlank()) throw new IOException("Missing model archive member name");
        try {
            Path relative = Path.of(name.replace('\\', '/'));
            Path target = root.resolve(relative).normalize();
            if (relative.isAbsolute() || target.equals(root) || !target.startsWith(root)
                    || root.relativize(target).getNameCount() > MAX_DIRECTORY_DEPTH) {
                throw new IOException("Invalid model archive member path");
            }
            return target;
        } catch (InvalidPathException e) {
            throw new IOException("Invalid model archive member path", e);
        }
    }

    @Override
    public void close() throws IOException {
        if (Files.notExists(root)) return;
        if (!root.toRealPath().equals(root)) throw new IOException("Model archive staging directory changed");
        try (var entries = Files.walk(root)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        }
    }
}
