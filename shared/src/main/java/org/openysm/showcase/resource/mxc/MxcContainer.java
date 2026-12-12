package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.internal.zstd.ModelZstd;
import org.apache.commons.codec.digest.Blake3;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Reads complete inline mixel/character containers from the 3.0-snapshot1 format. */
final class MxcContainer {
    private static final byte[] MAGIC = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'Y', 'S', 'G', 'P', '2', '\n', '\n'};
    private static final int MAX_FILE_SIZE = 128 << 20;
    private static final int MAX_LOGICAL_SIZE = 256 * 1024 * 1024;
    private static final int MAX_SUMMARY_SIZE = 16 * 1024;
    private static final int BASE_HEADER_SIZE = 64;
    private static final int HASH_SIZE = 32;
    private static final int VERIFICATION_PREFIX_SIZE = HASH_SIZE + Short.BYTES;
    private static final int DESCRIPTOR_FIELDS_SIZE = 3 * Integer.BYTES + Byte.BYTES + HASH_SIZE;
    private static final String VERSION = "0.1.2-unstable";
    private static final String SCHEMA = "mixel/character";
    private static final String VERIFICATION = "verification";
    private static final String MANIFEST = "manifest";
    private static final String ZSTD = "zstd";
    private static final int ZSTD_MAGIC = 0xfd2fb528;
    private static final int ZSTD_SKIPPABLE_MAGIC = 0x184d2a50;
    private static final int ZSTD_DICTIONARY_ID_BITS = 0b11;
    private static final Set<String> MEDIA_ENCODINGS = Set.of("PNG", "JPEG", "WEBP", "AVIF", "RGBA", "ZTX");
    private static final Pattern BLOB_NAME = Pattern.compile("blob-[1-9][0-9]{0,9}");
    private static final Pattern HASH_MODEL_ID = Pattern.compile("hash:[0-9a-f]{64}");
    private static final Pattern NAMED_MODEL_ID = Pattern.compile("[A-Za-z_-][0-9A-Za-z_-]{0,31}/[A-Za-z_-][0-9A-Za-z_-]{0,31}");
    private static final String VERSION_NUMBER = "(?:0|[1-9][0-9]*)";
    private static final String PRERELEASE_IDENTIFIER = "(?:" + VERSION_NUMBER + "|[0-9]*[A-Za-z-][0-9A-Za-z-]*)";
    private static final Pattern SEMVER = Pattern.compile(VERSION_NUMBER + "\\." + VERSION_NUMBER + "\\." + VERSION_NUMBER
            + "(?:-" + PRERELEASE_IDENTIFIER + "(?:\\." + PRERELEASE_IDENTIFIER + ")*)?"
            + "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");

    private final byte[] bytes;
    private final Map<String, Payload> chunks;
    private final String modelId;
    private final String identity;
    private final Set<String> verified = new HashSet<>();
    private int remainingDecodeBudget = MAX_LOGICAL_SIZE;

    private MxcContainer(byte[] bytes, Map<String, Payload> chunks, String modelId, String identity) {
        this.bytes = bytes;
        this.chunks = Collections.unmodifiableMap(chunks);
        this.modelId = modelId;
        this.identity = identity;
    }

    static MxcContainer open(Path file) throws IOException {
        byte[] bytes = readFile(file);
        int headerOffset = readSummary(bytes);
        ByteBuffer header = region(bytes, headerOffset, BASE_HEADER_SIZE);
        int headerSize = Short.toUnsignedInt(header.getShort());
        int major = Byte.toUnsignedInt(header.get());
        int minor = Short.toUnsignedInt(header.getShort());
        int patch = Short.toUnsignedInt(header.getShort());
        String qualifier = fixedAscii(header, 13, "wire qualifier");
        String wireVersion = major + "." + minor + "." + patch + (qualifier.isEmpty() ? "" : "-" + qualifier);
        if (!VERSION.equals(wireVersion)) {
            throw invalid("unsupported wire version " + wireVersion);
        }
        if (!SCHEMA.equals(fixedAscii(header, 32, "schema ID"))) {
            throw invalid("unsupported schema ID");
        }
        int propertyCount = header.getShort();
        int chunkCount = header.getShort();
        int propertySize = header.getInt();
        int tableSize = header.getInt();
        if (headerSize < BASE_HEADER_SIZE || propertyCount < 0 || chunkCount < 2) {
            throw invalid("invalid header size or descriptor counts");
        }
        // The entire header, including extensions, is covered by the verification digest.
        int propertyOffset = checkedEnd(headerOffset, headerSize, bytes.length, "header");
        int tableOffset = checkedEnd(propertyOffset, propertySize, bytes.length, "properties");
        int dataOffset = checkedEnd(tableOffset, tableSize, bytes.length, "chunk table");
        String modelId = readProperties(region(bytes, propertyOffset, propertySize), propertyCount);

        ByteBuffer table = region(bytes, tableOffset, tableSize);
        var names = new LinkedHashMap<String, Payload>();
        Payload verification = readDescriptor(table, dataOffset, bytes.length);
        int cursor = verification.end();
        long logicalSize = 0;
        for (int index = 1; index < chunkCount; index++) {
            Payload payload = readDescriptor(table, cursor, bytes.length);
            Chunk chunk = payload.chunk();
            validateOrdinary(chunk, index == 1);
            if (names.putIfAbsent(chunk.name(), payload) != null) {
                throw invalid("duplicate chunk " + chunk.name());
            }
            logicalSize += chunk.encoding().equals(ZSTD) ? chunk.decodeSize() : chunk.storedSize();
            if (logicalSize > MAX_LOGICAL_SIZE) {
                throw invalid("cumulative logical size exceeds 256 MiB");
            }
            cursor = payload.end();
        }
        if (table.hasRemaining()) {
            throw invalid("extra bytes in chunk table");
        }
        String identity = verifyPreamble(bytes, dataOffset, verification);
        if (cursor != bytes.length) {
            throw invalid("trailing bytes after the last chunk");
        }
        cursor = verification.end();
        for (Payload payload : names.values()) {
            for (int offset = cursor; offset < payload.offset(); offset++) {
                if (bytes[offset] != 0) {
                    throw invalid("nonzero alignment padding before " + payload.chunk().name());
                }
            }
            cursor = payload.end();
        }
        return new MxcContainer(bytes, names, modelId, identity);
    }

    /** Returns an independent copy of the verified logical bytes. */
    synchronized byte[] read(Chunk chunk) throws IOException {
        Payload payload = chunk == null ? null : chunks.get(chunk.name());
        if (payload == null || payload.chunk() != chunk) {
            throw invalid("unknown chunk descriptor");
        }
        return verify(payload, true);
    }

    Chunk manifest() {
        return chunk(MANIFEST);
    }

    Chunk chunk(String name) {
        Payload payload = chunks.get(name);
        return payload == null ? null : payload.chunk();
    }

    /** Lists ordinary chunks in file order. The verification record is checked at open. */
    Set<String> chunkNames() {
        return chunks.keySet();
    }

    String modelId() {
        return modelId;
    }

    String identity() {
        return identity;
    }

    synchronized void verifyRemaining() throws IOException {
        for (Payload payload : chunks.values()) {
            if (!verified.contains(payload.chunk().name())) {
                verify(payload, false);
            }
        }
    }

    private byte[] verify(Payload payload, boolean read) throws IOException {
        Chunk chunk = payload.chunk();
        boolean compressed = chunk.encoding().equals(ZSTD);
        byte[] decoded = compressed ? decode(payload) : null;
        if (!verified.contains(chunk.name())) {
            byte[] digest = compressed ? hash(decoded, 0, decoded.length)
                    : hash(bytes, payload.offset(), chunk.storedSize());
            if (!Arrays.equals(digest, payload.hash())) {
                throw invalid("BLAKE3 mismatch for " + chunk.name());
            }
            verified.add(chunk.name());
        }
        if (!read) {
            return null;
        }
        return compressed ? decoded : Arrays.copyOfRange(bytes, payload.offset(), payload.end());
    }

    private byte[] decode(Payload payload) throws IOException {
        Chunk chunk = payload.chunk();
        if (chunk.decodeSize() > remainingDecodeBudget) {
            throw invalid("cumulative Zstandard decoding exceeds 256 MiB");
        }
        remainingDecodeBudget -= chunk.decodeSize();
        try {
            return decodeZstd(bytes, payload.offset(), chunk.storedSize(), chunk.decodeSize());
        } catch (IOException failure) {
            throw new IOException("Invalid MXC: Zstandard payload for " + chunk.name() + ": " + failure.getMessage(), failure);
        }
    }

    /** Decodes an exact range of Zstandard frames for a size already reserved by the caller. */
    static byte[] decodeZstd(byte[] data, int offset, int length, int expectedSize) throws IOException {
        if (offset < 0 || length < 0 || offset > data.length - length || length > MAX_FILE_SIZE
                || expectedSize < 0 || expectedSize > MAX_LOGICAL_SIZE) {
            throw new IOException("Zstandard sizes out of range");
        }
        ByteBuffer stream = region(data, offset, length);
        var decoder = new ModelZstd.Decoder();
        byte[] decoded = null;
        int written = 0;
        while (stream.hasRemaining()) {
            int start = stream.position();
            if (stream.remaining() < 5) throw new IOException("Truncated Zstandard frame header");
            int magic = stream.getInt();
            if ((magic & 0xfffffff0) == ZSTD_SKIPPABLE_MAGIC) {
                if (stream.remaining() < 4) throw new IOException("Truncated skippable frame");
                skip(stream, stream.getInt());
                continue;
            }
            if (magic != ZSTD_MAGIC) throw new IOException("Invalid Zstandard frame magic");
            skipStandardFrame(stream);
            if (decoded == null) decoded = new byte[expectedSize];
            written += decoder.decode(data, offset + start, stream.position() - start, decoded, written);
        }
        if (decoded == null) throw new IOException("No standard Zstandard frame");
        if (written != expectedSize) throw new IOException("Zstandard decoded size mismatch");
        return decoded;
    }

    // RFC 8878: locate each frame without relying on JNI or skipping validation of later headers.
    private static void skipStandardFrame(ByteBuffer stream) throws IOException {
        int descriptor = Byte.toUnsignedInt(stream.get());
        if ((descriptor & ZSTD_DICTIONARY_ID_BITS) != 0) throw new IOException("Zstandard dictionary metadata is unsupported");
        if ((descriptor & 8) != 0) throw new IOException("Reserved Zstandard frame flag");
        boolean single = (descriptor & 32) != 0;
        int sizeFlag = descriptor >>> 6;
        if (!single) skip(stream, 1);
        if (sizeFlag != 0 || single) skip(stream, 1 << sizeFlag);
        int header;
        do {
            if (stream.remaining() < 3) throw new IOException("Truncated Zstandard block header");
            header = Short.toUnsignedInt(stream.getShort()) | Byte.toUnsignedInt(stream.get()) << 16;
            int type = (header >>> 1) & 3;
            int size = header >>> 3;
            if (type == 3 || size > 128 * 1024) throw new IOException("Invalid Zstandard block");
            skip(stream, type == 1 ? 1 : size);
        } while ((header & 1) == 0);
        if ((descriptor & 4) != 0) skip(stream, 4);
    }

    private static void skip(ByteBuffer stream, int size) throws IOException {
        if (size < 0 || size > stream.remaining()) throw new IOException("Invalid Zstandard frame size");
        stream.position(stream.position() + size);
    }

    private static byte[] readFile(Path file) throws IOException {
        long length = Files.size(file);
        if (length > MAX_FILE_SIZE || length < MAGIC.length + 1 + BASE_HEADER_SIZE) {
            throw invalid("file size out of range");
        }
        try (var input = Files.newInputStream(file)) {
            byte[] content = new byte[(int) length];
            if (input.readNBytes(content, 0, content.length) != content.length) {
                throw invalid("file ended before its declared length");
            }
            if (input.read() != -1) throw invalid("file grew during read");
            return content;
        }
    }

    private static int readSummary(byte[] bytes) throws IOException {
        if (!Arrays.equals(bytes, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) {
            throw invalid("wrong magic");
        }
        int limit = Math.min(bytes.length - 1, MAGIC.length + MAX_SUMMARY_SIZE);
        for (int end = MAGIC.length; end <= limit; end++) {
            if (bytes[end] == 0) {
                try {
                    StandardCharsets.UTF_8.newDecoder().decode(region(bytes, MAGIC.length, end - MAGIC.length));
                } catch (CharacterCodingException failure) {
                    throw new IOException("Invalid MXC: malformed UTF-8 summary", failure);
                }
                checkedEnd(end + 1, BASE_HEADER_SIZE, bytes.length, "base header");
                return end + 1;
            }
        }
        throw invalid("missing summary terminator within 16 KiB");
    }

    private static String readProperties(ByteBuffer properties, int count) throws IOException {
        var seen = new BitSet();
        String version = null;
        String vendor = null;
        String modelId = null;
        for (int index = 0; index < count; index++) {
            requireBytes(properties, Short.BYTES, "property type");
            int type = properties.getShort();
            if (type < 0 || seen.get(type)) {
                throw invalid("invalid or duplicate property type " + type);
            }
            seen.set(type);
            String value = shortAscii(properties, "property value");
            switch (type) {
                case 0 -> version = value;
                case 1 -> vendor = value;
                case 2 -> modelId = value;
                default -> { }
            }
        }
        if (properties.hasRemaining()) {
            throw invalid("extra bytes in properties");
        }
        if (vendor == null || vendor.isBlank()) {
            throw invalid("missing model vendor property");
        }
        if (!VERSION.equals(version)) {
            throw invalid("unsupported model schema version " + version);
        }
        if (!validModelId(modelId)) {
            throw invalid("invalid model ID property");
        }
        return modelId;
    }

    private static boolean validModelId(String modelId) {
        if (modelId == null || modelId.length() > 194) {
            return false;
        }
        if (HASH_MODEL_ID.matcher(modelId).matches()) {
            return true;
        }
        int separator = modelId.indexOf('@');
        if (separator < 0) {
            return NAMED_MODEL_ID.matcher(modelId).matches();
        }
        String version = modelId.substring(separator + 1);
        return version.length() <= 128 && NAMED_MODEL_ID.matcher(modelId.substring(0, separator)).matches()
                && SEMVER.matcher(version).matches();
    }

    private static Payload readDescriptor(ByteBuffer table, int cursor, int fileLength) throws IOException {
        String name = shortAscii(table, "chunk name");
        String encoding = shortAscii(table, "chunk encoding");
        requireBytes(table, DESCRIPTOR_FIELDS_SIZE, "chunk descriptor");
        int size = table.getInt();
        int decodeSize = table.getInt();
        int flags = table.getInt();
        int alignmentShift = Byte.toUnsignedInt(table.get());
        if (flags != 0 || alignmentShift > 8) {
            throw invalid("invalid flags or alignment for " + name);
        }
        int alignment = 1 << alignmentShift;
        int offset = checkedEnd(cursor, (alignment - cursor % alignment) % alignment, fileLength, "alignment padding");
        int end = checkedEnd(offset, size, fileLength, "stored bytes for " + name);
        byte[] hash = new byte[HASH_SIZE];
        table.get(hash);
        return new Payload(new Chunk(name, encoding, size, decodeSize), offset, end, alignmentShift, hash);
    }

    private static void validateOrdinary(Chunk chunk, boolean first) throws IOException {
        String name = chunk.name();
        String encoding = chunk.encoding();
        if (first) {
            if (!MANIFEST.equals(name) || !encoding.isEmpty() || chunk.storedSize() == 0 || chunk.decodeSize() != 0) {
                throw invalid("first ordinary chunk must be a nonempty direct manifest");
            }
        } else if (!name.equals("thumb-button") && !name.equals("thumb-icon")
                && !(BLOB_NAME.matcher(name).matches() && Long.parseLong(name.substring(5)) <= 0xffff_ffffL)) {
            throw invalid("invalid model chunk name " + name);
        }
        if (encoding.equals(ZSTD)) {
            if (chunk.storedSize() == 0 || chunk.decodeSize() < 0 || chunk.decodeSize() > MAX_LOGICAL_SIZE) {
                throw invalid("invalid Zstandard sizes for " + name);
            }
        } else if (!encoding.isEmpty() && !MEDIA_ENCODINGS.contains(encoding.toUpperCase(Locale.ROOT))) {
            throw invalid("unsupported encoding for " + name + ": " + encoding);
        }
    }

    private static String verifyPreamble(byte[] bytes, int dataOffset, Payload payload) throws IOException {
        Chunk chunk = payload.chunk();
        if (!VERIFICATION.equals(chunk.name()) || !"BLAKE3".equals(chunk.encoding())
                || chunk.decodeSize() != 0 || payload.alignmentShift() != 0 || chunk.storedSize() < VERIFICATION_PREFIX_SIZE
                || !Arrays.equals(payload.hash(), new byte[HASH_SIZE])) {
            throw invalid("invalid verification descriptor");
        }
        ByteBuffer verification = region(bytes, dataOffset, chunk.storedSize());
        byte[] declared = new byte[HASH_SIZE];
        verification.get(declared);
        int signatureLength = Short.toUnsignedInt(verification.getShort());
        if (signatureLength != verification.remaining()) {
            throw invalid("invalid verification payload length");
        }
        byte[] calculated = hash(bytes, 0, dataOffset);
        if (!Arrays.equals(declared, calculated)) {
            throw invalid("BLAKE3 mismatch for container metadata");
        }
        return HexFormat.of().formatHex(calculated);
    }

    private static byte[] hash(byte[] input, int offset, int length) {
        return Blake3.initHash().update(input, offset, length).doFinalize(HASH_SIZE);
    }

    private static String fixedAscii(ByteBuffer input, int width, String field) throws IOException {
        int start = input.position();
        int length = 0;
        boolean padding = false;
        for (int index = 0; index < width; index++) {
            byte value = input.get();
            if (value == 0) {
                padding = true;
            } else if (value < 0 || padding) {
                throw invalid("invalid ASCII or padding in " + field);
            } else {
                length++;
            }
        }
        return new String(input.array(), input.arrayOffset() + start, length, StandardCharsets.US_ASCII);
    }

    private static String shortAscii(ByteBuffer input, String field) throws IOException {
        requireBytes(input, Byte.BYTES, field);
        int length = Byte.toUnsignedInt(input.get());
        requireBytes(input, length, field);
        int start = input.position();
        for (int index = 0; index < length; index++) {
            if (input.get() <= 0) {
                throw invalid("invalid ASCII in " + field);
            }
        }
        return new String(input.array(), input.arrayOffset() + start, length, StandardCharsets.US_ASCII);
    }

    private static ByteBuffer region(byte[] input, int offset, int size) {
        return ByteBuffer.wrap(input, offset, size).slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int checkedEnd(int start, int size, int limit, String field) throws IOException {
        if (size < 0 || size > limit - start) {
            throw invalid("out-of-bounds " + field);
        }
        return start + size;
    }

    private static void requireBytes(ByteBuffer input, int size, String field) throws IOException {
        if (input.remaining() < size) {
            throw invalid("truncated " + field);
        }
    }

    private static IOException invalid(String reason) {
        return new IOException("Invalid MXC: " + reason);
    }

    record Chunk(String name, String encoding, int storedSize, int decodeSize) { }

    private record Payload(Chunk chunk, int offset, int end, int alignmentShift, byte[] hash) { }
}
