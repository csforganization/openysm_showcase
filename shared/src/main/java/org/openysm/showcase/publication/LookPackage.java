package org.openysm.showcase.publication;

import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;

/** Versioned, render-only player assets. No legacy serialization or client assembly runs here. */
public final class LookPackage {
    public static final int VERSION = 5;
    static final int MAX_FORM_ID_BYTES = 256;
    static final int MAX_FORMS_PER_BUTTON = 256;
    public static final int MAX_FORM_OPTIONS = 256;
    public static final float MAX_FORM_INPUT = 1_000_000f;
    private static final int MAGIC = 0x59534D4C; // YSML
    private static final int HEADER_BYTES = 8;
    private static final int BUFFER_BYTES = 32 * 1024;

    private LookPackage() {}

    public record Descriptor(String sha256, int packedBytes, int unpackedBytes) {}

    /** Validation/writer rules for a peer dialect; the body format remains LOOK v5. */
    public enum Profile {
        CURRENT(Integer.MAX_VALUE, 0, 0, 16 * 1024 * 1024, Float.MAX_VALUE, Float.MAX_VALUE,
                131072f, 14 * 86400f, Float.MAX_VALUE, true, true),
        // v19 accepted the widened geometry/clip rules but retained the decoded resource estimate.
        V19(Integer.MAX_VALUE, 0, 0, 16 * 1024 * 1024, Float.MAX_VALUE, Float.MAX_VALUE,
                131072f, 14 * 86400f, Float.MAX_VALUE, true, true),
        // Frozen physical side limit in the released v17 reader, not today's local image decoder.
        V17(2048, 16L * 1024 * 1024, 96L * 1024 * 1024, 8 * 1024 * 1024,
                65536f, 65536f, 65536f, 86400f, 1_000_000f, false, false);

        final int maxTextureDimension;
        final long maxTexturePixels;
        final long maxLocalTextureBytes;
        final int maxTotalSoundBytes;
        final float maxAtlasDimension;
        final float maxBounds;
        final float maxBonePivot;
        final float maxClipSeconds;
        final float maxChannelValue;
        final boolean allowEmptyBoneName;
        final boolean extendedClipNames;

        Profile(int maxTextureDimension, long maxTexturePixels, long maxLocalTextureBytes,
                int maxTotalSoundBytes, float maxAtlasDimension, float maxBounds, float maxBonePivot,
                float maxClipSeconds, float maxChannelValue, boolean allowEmptyBoneName, boolean extendedClipNames) {
            this.maxTextureDimension = maxTextureDimension;
            this.maxTexturePixels = maxTexturePixels;
            this.maxLocalTextureBytes = maxLocalTextureBytes;
            this.maxTotalSoundBytes = maxTotalSoundBytes;
            this.maxAtlasDimension = maxAtlasDimension;
            this.maxBounds = maxBounds;
            this.maxBonePivot = maxBonePivot;
            this.maxClipSeconds = maxClipSeconds;
            this.maxChannelValue = maxChannelValue;
            this.allowEmptyBoneName = allowEmptyBoneName;
            this.extendedClipNames = extendedClipNames;
        }
    }

    /** The descriptor and main-entity texture names verified from the same frame. */
    public record VerifiedBody(Descriptor descriptor, Set<String> textures, Set<Profile> readers) {}

    /** Stable diagnostic categories; they do not change the runtime package format. */
    public enum Problem { AUDIO, EXPRESSION, RESOURCE, TEXTURE, SIZE, PACKED_SIZE, NUMERIC }

    public static final class Rejected extends IOException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        private final Problem problem;
        private final String field;

        private Rejected(Problem problem, String reason) {
            this(problem, reason, "");
        }

        private Rejected(Problem problem, String reason, String field) {
            super("Look package: " + reason + (field.isEmpty() ? "" : " [field=" + field + "]"));
            this.problem = problem;
            this.field = field;
        }

        public Problem problem() { return problem; }
        public String field() { return field; }
    }

    /** A codec/runtime failure is independent of the incoming model bytes. */
    public static final class CodecUnavailable extends IOException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        private CodecUnavailable(Error cause) {
            super("Look package: Zstandard unavailable", cause);
        }
    }

    private static CodecUnavailable codecFailure(Error error) {
        if (error instanceof LinkageError || error.getCause() instanceof LinkageError) return new CodecUnavailable(error);
        throw error;
    }

    static Rejected rejected(Problem problem, String reason) { return new Rejected(problem, reason); }
    static Rejected numeric(String field) { return new Rejected(Problem.NUMERIC, "numeric value is out of bounds", field); }

    /** The current upload policy only caps the packed frame. The wire length is a signed int. */
    public static Descriptor pack(RawYsmModel model, Path target, int maxPacked) throws IOException {
        return pack(model, target, maxPacked, Integer.MAX_VALUE);
    }

    /** Writes to the caller's target, which can contain a partial package if writing fails. */
    public static Descriptor pack(RawYsmModel model, Path target, int maxPacked, int maxUnpacked) throws IOException {
        return pack(model, target, maxPacked, maxUnpacked, Profile.CURRENT);
    }

    public static Descriptor pack(RawYsmModel model, Path target, int maxPacked, int maxUnpacked,
                                  Profile profile) throws IOException {
        Objects.requireNonNull(model);
        if (maxPacked <= HEADER_BYTES) throw rejected(Problem.PACKED_SIZE, "packed byte limit is smaller than a frame");
        checkLimits(maxPacked, maxUnpacked);
        MessageDigest sha256 = digest();
        try (var file = new BufferedOutputStream(Files.newOutputStream(target), BUFFER_BYTES)) {
            var packed = new LimitedOutput(new DigestOutputStream(file, sha256), maxPacked, Problem.PACKED_SIZE);
            var header = new DataOutputStream(packed);
            header.writeInt(MAGIC);
            header.writeInt(VERSION);
            LimitedOutput raw;
            LookPackagePayload writer;
            try (var compressed = LookPackageFrame.output(packed)) {
                var body = new BufferedOutputStream(compressed, BUFFER_BYTES);
                raw = new LimitedOutput(body, maxUnpacked, Problem.SIZE);
                writer = LookPackagePayload.write(new DataOutputStream(raw), raw::remaining, model, profile);
                body.flush();
            }
            int packedBytes = maxPacked - packed.remaining();
            writer.readers(packedBytes, maxUnpacked - raw.remaining());
            return descriptor(sha256, packedBytes, maxUnpacked - raw.remaining());
        } catch (LinkageError | AssertionError error) {
            throw codecFailure(error);
        }
    }

    /** Reads one exact frame, leaving the caller's stream open and bytes after the frame unread. */
    public static RawYsmModel read(InputStream source, int packedBytes, int maxUnpacked) throws IOException {
        return read(source, packedBytes, maxUnpacked, Profile.CURRENT);
    }

    public static RawYsmModel read(InputStream source, int packedBytes, int maxUnpacked, Profile profile) throws IOException {
        return decode(source, packedBytes, maxUnpacked, true, profile, false).model();
    }

    /** Reads a frame whose exact packed and unpacked lengths are already known. */
    public static RawYsmModel readExact(InputStream source, int packedBytes, int unpackedBytes) throws IOException {
        return readExact(source, packedBytes, unpackedBytes, Profile.CURRENT);
    }

    public static RawYsmModel readExact(InputStream source, int packedBytes, int unpackedBytes,
                                        Profile profile) throws IOException {
        Decoded decoded = decode(source, packedBytes, unpackedBytes, true, profile, false);
        if (decoded.unpackedBytes() != unpackedBytes) throw invalid("unpacked size differs from the descriptor");
        return decoded.model();
    }

    /** Streams the file once to check its schema and hash, discarding pixel and sound bytes using a fixed buffer. */
    public static Descriptor validate(Path source, int maxPacked, int maxUnpacked) throws IOException {
        return validate(source, maxPacked, maxUnpacked, false, Profile.CURRENT).descriptor();
    }

    public static Descriptor validate(Path source, int maxPacked, int maxUnpacked, Profile profile) throws IOException {
        return validate(source, maxPacked, maxUnpacked, false, profile).descriptor();
    }

    /** Validates the exact finite body without closing the caller's stream. */
    public static Descriptor validate(InputStream source, int packedBytes, int maxUnpacked) throws IOException {
        return validate(source, packedBytes, maxUnpacked, false, Profile.CURRENT).descriptor();
    }

    public static Descriptor validate(InputStream source, int packedBytes, int maxUnpacked, Profile profile) throws IOException {
        return validate(source, packedBytes, maxUnpacked, false, profile).descriptor();
    }

    public static VerifiedBody verifyBody(Path source, int maxPacked, int maxUnpacked) throws IOException {
        return verifyBody(source, maxPacked, maxUnpacked, Profile.CURRENT);
    }

    public static VerifiedBody verifyBody(Path source, int maxPacked, int maxUnpacked,
                                          Profile profile) throws IOException {
        return validate(source, maxPacked, maxUnpacked, true, profile);
    }

    public static VerifiedBody verifyBody(InputStream source, int packedBytes, int maxUnpacked) throws IOException {
        return verifyBody(source, packedBytes, maxUnpacked, Profile.CURRENT);
    }

    public static VerifiedBody verifyBody(InputStream source, int packedBytes, int maxUnpacked,
                                          Profile profile) throws IOException {
        return validate(source, packedBytes, maxUnpacked, true, profile);
    }

    private static VerifiedBody validate(Path source, int maxPacked, int maxUnpacked, boolean textures,
                                         Profile profile) throws IOException {
        checkLimits(maxPacked, maxUnpacked);
        try (var channel = FileChannel.open(source, java.nio.file.StandardOpenOption.READ, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            long length = channel.size();
            if (length > maxPacked) throw invalid("packed size limit exceeded");
            return validate(Channels.newInputStream(channel), (int) length, maxUnpacked, textures, profile);
        }
    }

    private static VerifiedBody validate(InputStream source, int packedBytes, int maxUnpacked, boolean textures,
                                         Profile profile) throws IOException {
        MessageDigest sha256 = digest();
        Decoded decoded = decode(new DigestInputStream(source, sha256), packedBytes, maxUnpacked, false, profile, textures);
        if (source.read() != -1) throw invalid("trailing packed bytes");
        return new VerifiedBody(descriptor(sha256, packedBytes, decoded.unpackedBytes()),
                textures ? Collections.unmodifiableSet(new HashSet<>(decoded.model().mainEntity.textures.keySet())) : Set.of(),
                decoded.readers());
    }

    static boolean validFormId(String id) {
        return id != null && id.length() <= MAX_FORM_ID_BYTES
                && id.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= MAX_FORM_ID_BYTES
                && id.chars().noneMatch(Character::isISOControl);
    }

    static IOException invalid(String reason) {
        return new IOException("Look package: " + reason);
    }

    private static void checkLimits(int packedBytes, int maxUnpacked) throws IOException {
        if (packedBytes <= HEADER_BYTES || maxUnpacked <= 0) throw invalid("invalid size limits or empty frame");
    }

    private static Decoded decode(InputStream source, int packedBytes, int maxUnpacked, boolean materialize,
                                  Profile profile, boolean classify) throws IOException {
        checkLimits(packedBytes, maxUnpacked);
        var packed = new LimitedInput(source, packedBytes);
        var header = new DataInputStream(packed);
        if (header.readInt() != MAGIC) throw invalid("wrong magic");
        if (header.readInt() != VERSION) throw invalid("unsupported version");
        try (var compressed = new LookPackageFrame.Input(packed)) {
            var body = new BufferedInputStream(new LimitedInput(compressed, maxUnpacked), BUFFER_BYTES);
            var raw = new LimitedInput(body, maxUnpacked);
            var reader = new LookPackagePayload(new DataInputStream(raw), null, raw::remaining, materialize, profile, classify);
            RawYsmModel model = reader.model(new RawYsmModel());
            if (body.read() != -1) throw invalid("trailing payload");
            // Probe beyond the byte budget so excess output cannot masquerade as a complete body.
            if (compressed.read() != -1) throw invalid("unpacked size limit exceeded");
            if (packed.remaining() != 0) throw invalid("trailing packed frame");
            int length = maxUnpacked - raw.remaining();
            return new Decoded(model, length, reader.readers(packedBytes, length));
        } catch (LinkageError | AssertionError error) {
            throw codecFailure(error);
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static Descriptor descriptor(MessageDigest digest, int packed, int unpacked) {
        return new Descriptor(HexFormat.of().formatHex(digest.digest()), packed, unpacked);
    }

    private record Decoded(RawYsmModel model, int unpackedBytes, Set<Profile> readers) {}

    private static final class LimitedInput extends FilterInputStream {
        private int remaining;

        LimitedInput(InputStream source, int remaining) {
            super(source);
            this.remaining = remaining;
        }

        int remaining() { return remaining; }

        @Override
        public int read() throws IOException {
            if (remaining == 0) return -1;
            int value = in.read();
            if (value >= 0) remaining--;
            return value;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (remaining == 0) return -1;
            int count = in.read(bytes, offset, Math.min(length, remaining));
            if (count > 0) remaining -= count;
            return count;
        }
    }

    private static final class LimitedOutput extends FilterOutputStream {
        private int remaining;

        private final Problem problem;

        LimitedOutput(OutputStream target, int remaining, Problem problem) {
            super(target);
            this.remaining = remaining;
            this.problem = problem;
        }

        int remaining() { return remaining; }

        @Override
        public void write(int value) throws IOException {
            spend(1);
            out.write(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            spend(length);
            out.write(bytes, offset, length);
        }

        private void spend(int length) throws IOException {
            if (length > remaining) throw rejected(problem, "size limit exceeded while packing");
            remaining -= length;
        }
    }
}
