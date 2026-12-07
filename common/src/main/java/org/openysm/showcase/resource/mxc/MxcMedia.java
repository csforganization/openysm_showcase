package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.audio.ModelOggTrack;
import org.openysm.showcase.resource.ModelImageDecoder;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawDataFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawImage;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;
import org.openysm.showcase.util.DigestUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;

/** Resolves the manifest's typed blob references and verifies images and audio before caching. */
final class MxcMedia {
    private static final long MAX_PIXELS = 16L << 20;
    private static final int MAX_IMAGES = 128;
    private static final long MAX_IMAGE_BYTES = 96L << 20;
    private static final int MAX_SOUND_BYTES = 16 << 20;
    private static final long MAX_AUDIO_BYTES = 64L << 20;
    private static final int MAX_OGG_BLOCK = 57_344;
    private static final byte[] OPUS_HEAD = "OpusHead".getBytes(StandardCharsets.US_ASCII);

    private final MxcContainer container;
    private final Map<Integer, String> roles = new HashMap<>();
    private final Map<Integer, Image> images = new HashMap<>();
    private long pixels;
    private int imageReferences;
    private long imageBytes;
    private long audioBytes;

    MxcMedia(MxcContainer container) {
        this.container = container;
    }

    byte[] definition(int id, int max, String role) throws IOException {
        MxcContainer.Chunk chunk = claim(id, role);
        int logicalSize = chunk.encoding().equals("zstd") ? chunk.decodeSize() : chunk.storedSize();
        if (logicalSize > max || !(chunk.encoding().equals("zstd") || chunk.encoding().isEmpty())) {
            throw new IOException("MXC definition or strings blob is outside its bounds");
        }
        return container.read(chunk);
    }

    RawTexture texture(String name, MxcProto texture) throws IOException {
        Image base = image(texture.requiredMessage(1));
        var result = new RawTexture();
        result.name = name;
        result.data = base.data;
        result.imageFormat = base.format;
        result.width = base.width;
        result.height = base.height;
        result.hash = base.hash;
        result.unknownFlag = 1;
        for (int field = 2; field <= 3; field++) {
            MxcProto layer = texture.message(field);
            if (layer == null) continue;
            Image map = image(layer);
            var material = new RawTexture.SubTexture();
            material.data = map.data;
            material.imageFormat = map.format;
            material.width = map.width;
            material.height = map.height;
            material.hash = map.hash;
            material.specularType = field - 1;
            material.unknownFlag = 1;
            result.subTextures.add(material);
        }
        return result;
    }

    RawImage presentation(MxcProto descriptor, String name) throws IOException {
        return modelImage(image(descriptor), name);
    }

    void verifyPreview(String chunkName, int source) throws IOException {
        var chunk = container.chunk(chunkName);
        if (source < 0 || source > 2 || (chunk == null) != (source == 0)) {
            throw new IOException("MXC preview source does not match the file");
        }
        if (chunk != null) {
            int width = chunk.decodeSize() >>> 16;
            int height = chunk.decodeSize() & 0xffff;
            var spec = new ImageSpec(chunk.encoding(), width, height);
            reserveImage(chunk, spec);
            decodeImage(chunk, spec);
        }
    }

    private static RawImage modelImage(Image source, String name) {
        var output = new RawImage();
        output.data = source.data;
        output.name = name;
        output.format = source.format;
        output.width = source.width;
        output.height = source.height;
        output.unknownFlag = 1;
        return output;
    }

    private Image image(MxcProto descriptor) throws IOException {
        int id = descriptor.integer(1, 0);
        String format = descriptor.text(2, "", 16).toUpperCase(Locale.ROOT);
        int width = descriptor.integer(3, 0);
        int height = descriptor.integer(4, 0);
        if (descriptor.integer(5, 0) != 1) throw new IOException("Unsupported MXC image frame count");
        var spec = new ImageSpec(format, width, height);
        MxcContainer.Chunk chunk = claim(id, "image");
        int dimensions = width << 16 | height;
        if ((!chunk.encoding().isEmpty() && !chunk.encoding().equalsIgnoreCase(format))
                || (chunk.decodeSize() != 0 && chunk.decodeSize() != dimensions)) {
            throw new IOException("MXC image descriptor differs from its blob");
        }
        reserveImage(chunk, spec);
        Image cached = images.get(id);
        if (cached != null && !cached.spec.equals(spec)) throw new IOException("Conflicting MXC image references");
        if (cached != null) return cached;
        Image result = decodeImage(chunk, spec);
        images.put(id, result);
        return result;
    }

    private void reserveImage(MxcContainer.Chunk chunk, ImageSpec spec) throws IOException {
        int width = spec.width;
        int height = spec.height;
        if (++imageReferences > MAX_IMAGES || width < 1 || height < 1
                || width > ModelImageDecoder.MAX_DIMENSION || height > ModelImageDecoder.MAX_DIMENSION
                || chunk.storedSize() < 1 || chunk.storedSize() > ModelImageDecoder.MAX_SOURCE_BYTES) {
            throw new IOException("MXC image exceeds its size bounds");
        }
        if ((imageBytes += chunk.storedSize()) > MAX_IMAGE_BYTES) throw new IOException("MXC stored image budget exceeded");
        if ((pixels += (long) width * height) > MAX_PIXELS) throw new IOException("MXC decoded image budget exceeded");
    }

    private Image decodeImage(MxcContainer.Chunk chunk, ImageSpec spec) throws IOException {
        int width = spec.width;
        int height = spec.height;
        int area = width * height;
        int format = switch (spec.format.toUpperCase(Locale.ROOT)) {
            case "RGBA", "ZTX" -> -1;
            case "PNG" -> 2;
            case "JPEG" -> 3;
            case "WEBP" -> 4;
            case "AVIF" -> 5;
            default -> throw new IOException("Unsupported MXC image encoding");
        };
        byte[] data = container.read(chunk);
        if (spec.format.equalsIgnoreCase("ZTX")) {
            // ztx1 is the snapshot's vendor extension, not a generic image format.
            var header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            if (data.length < 13 || header.getInt() != 0x3178747a || header.getInt() != width || header.getInt() != height) {
                throw new IOException("MXC ZTX dimensions do not match its descriptor");
            }
            data = MxcContainer.decodeZstd(data, 12, data.length - 12, area * 4);
        } else if (format == -1) {
            if (data.length != area * 4) throw new IOException("MXC RGBA length does not match its descriptor");
        } else {
            ModelImageDecoder.read(data, format, width, height);
        }
        return new Image(spec, data, format, width, height, DigestUtil.sha256Hex(data));
    }

    RawDataFile sound(MxcProto descriptor) throws IOException {
        int channels = descriptor.integer(3, 0);
        long samples = descriptor.longInteger(5, 0);
        if (!descriptor.text(2, "", 32).equals("OGG_OPUS") || channels < 1 || channels > 2
                || descriptor.integer(4, 0) != 48_000 || samples <= 0 || samples > 48_000L * 30 * 60) {
            throw new IOException("Unsupported MXC audio descriptor");
        }
        byte[] firstPage = descriptor.bytes(6, 47);
        if (firstPage.length != 47 || firstPage[5] != 2 || firstPage[26] != 1 || firstPage[27] != 19
                || !Arrays.equals(firstPage, 28, 36, OPUS_HEAD, 0, OPUS_HEAD.length)
                || firstPage[37] != channels || firstPage[46] != 0) {
            throw new IOException("Invalid MXC Opus identification page");
        }
        var header = ByteBuffer.wrap(firstPage).order(ByteOrder.LITTLE_ENDIAN);
        if (header.getLong(6) != 0 || header.getInt(18) != 0) throw new IOException("Invalid MXC Opus page position");
        int[] ids = descriptor.integers(7, 16_384);
        if (ids.length == 0) throw new IOException("Missing MXC audio blocks");
        int length = firstPage.length;
        var unique = new HashSet<Integer>();
        var chunks = new MxcContainer.Chunk[ids.length];
        for (int i = 0; i < ids.length; i++) {
            if (!unique.add(ids[i])) throw new IOException("Duplicate MXC audio block");
            var chunk = claim(ids[i], "audio");
            if (!chunk.encoding().isEmpty() || chunk.decodeSize() != 0 || chunk.storedSize() == 0
                    || (i > 0 && chunk.storedSize() > MAX_OGG_BLOCK) || chunk.storedSize() > MAX_SOUND_BYTES - length) {
                throw new IOException("Invalid MXC audio block size or storage encoding");
            }
            chunks[i] = chunk;
            length += chunk.storedSize();
        }
        if ((audioBytes += length) > MAX_AUDIO_BYTES) throw new IOException("MXC audio budget exceeded");
        byte[] stream = new byte[length];
        System.arraycopy(firstPage, 0, stream, 0, firstPage.length);
        int offset = firstPage.length;
        for (var chunk : chunks) {
            byte[] data = container.read(chunk);
            System.arraycopy(data, 0, stream, offset, data.length);
            offset += data.length;
        }
        ModelOggTrack.validateOpus(stream, samples);
        return new RawDataFile(DigestUtil.sha256Hex(stream), stream);
    }

    private MxcContainer.Chunk claim(int id, String role) throws IOException {
        if (id == 0) throw new IOException("Missing required MXC blob ID");
        var chunk = container.chunk("blob-" + Integer.toUnsignedString(id));
        if (chunk == null) throw new IOException("Missing referenced MXC blob");
        String previous = roles.putIfAbsent(id, role);
        if (previous != null && !previous.equals(role)) throw new IOException("MXC blob is used with conflicting types");
        return chunk;
    }

    private record ImageSpec(String format, int width, int height) {}

    private record Image(ImageSpec spec, byte[] data, int format, int width, int height, String hash) {}
}
