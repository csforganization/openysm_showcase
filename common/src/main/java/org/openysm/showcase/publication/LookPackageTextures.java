package org.openysm.showcase.publication;

import rip.ysm.imagestream.avif.AvifDecoder;
import rip.ysm.imagestream.webp.WebpDecoder;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Iterator;

import org.openysm.showcase.publication.LookPackage.Problem;

import static org.openysm.showcase.publication.LookPackage.rejected;

/** Normalizes trusted local images during packing. The wire decoder only sees fixed-size RGBA. */
final class LookPackageTextures {
    static final int MAX_DIMENSION = 2048;
    static final int MAX_SOURCE_BYTES = 24 * 1024 * 1024;

    private LookPackageTextures() {}

    static void writeRgba(DataOutputStream out, int width, int height, int format, byte[] source, int rgbaBytes) throws IOException {
        if (source == null || source.length == 0) throw rejected(Problem.TEXTURE, "missing texture pixels");
        if (format == -1) {
            if (source.length != rgbaBytes) throw rejected(Problem.TEXTURE, "RGBA texture length does not match its dimensions");
            out.write(source);
            return;
        }

        if (format == 0) format = detectSourceFormat(source);
        if (source.length > MAX_SOURCE_BYTES) throw rejected(Problem.TEXTURE, "local compressed texture is too large");
        BufferedImage image;
        try {
            image = switch (format) {
                case 1 -> readStandard("BMP", source, width, height);
                case 2 -> readStandard("PNG", source, width, height);
                case 3 -> readStandard("JPEG", source, width, height);
                case 4 -> readWebp(source, width, height);
                case 5 -> readAvif(source, width, height);
                default -> throw rejected(Problem.TEXTURE, "unsupported local texture format");
            };
        } catch (LookPackage.Rejected e) {
            throw e;
        } catch (Exception e) {
            throw rejected(Problem.TEXTURE, "failed to decode local texture");
        }
        if (image == null || image.getWidth() != width || image.getHeight() != height) {
            throw rejected(Problem.TEXTURE, "local texture dimensions do not match its header");
        }
        int[] argb = new int[width];
        byte[] rgba = new byte[width * 4];
        for (int y = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, argb, 0, width);
            for (int x = 0; x < width; x++) {
                int pixel = argb[x];
                int offset = x * 4;
                rgba[offset] = (byte) (pixel >>> 16);
                rgba[offset + 1] = (byte) (pixel >>> 8);
                rgba[offset + 2] = (byte) pixel;
                rgba[offset + 3] = (byte) (pixel >>> 24);
            }
            out.write(rgba);
        }
    }

    private static BufferedImage readStandard(String codec, byte[] source, int width, int height) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(codec);
        // Use the JDK provider's metadata-only dimensions before allocating the raster.
        while (readers.hasNext()) {
            ImageReader reader = readers.next();
            try {
                if (!"java.desktop".equals(reader.getClass().getModule().getName())) continue;
                try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
                    reader.setInput(input, true, true);
                    if (reader.getWidth(0) != width || reader.getHeight(0) != height) {
                        throw rejected(Problem.TEXTURE, "local texture dimensions do not match its header");
                    }
                    return reader.read(0);
                }
            } finally {
                reader.dispose();
            }
        }
        throw rejected(Problem.TEXTURE, "no standard decoder for local texture format " + codec);
    }

    private static BufferedImage readWebp(byte[] source, int width, int height) throws Exception {
        if (!webpDimensionsMatch(source, width, height)) {
            throw rejected(Problem.TEXTURE, "local WebP dimensions do not match its header");
        }
        return new WebpDecoder().read(source);
    }

    private static boolean webpDimensionsMatch(byte[] source, int width, int height) {
        if (detectSourceFormat(source) != 4) return false;
        ByteBuffer bytes = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
        if (Integer.toUnsignedLong(bytes.getInt(4)) + 8 != source.length) return false;
        int end = source.length;
        int cursor = 12;
        for (int chunks = 0; chunks < 4096 && end - cursor >= 8; chunks++) {
            int type = bytes.order(ByteOrder.BIG_ENDIAN).getInt(cursor);
            long size = Integer.toUnsignedLong(bytes.order(ByteOrder.LITTLE_ENDIAN).getInt(cursor + 4));
            int body = cursor + 8;
            if (size + (size & 1) > end - body) return false;
            if (type == 0x56503820) { // VP8 (lossy keyframe)
                return size >= 10 && bytes.get(body + 3) == (byte) 0x9d && bytes.get(body + 4) == 1
                        && bytes.get(body + 5) == 0x2a && (bytes.getShort(body + 6) & 0x3fff) == width
                        && (bytes.getShort(body + 8) & 0x3fff) == height;
            }
            if (type == 0x5650384c) { // VP8L (lossless)
                if (size < 5 || bytes.get(body) != 0x2f) return false;
                int dimensions = bytes.getInt(body + 1);
                return 1 + (dimensions & 0x3fff) == width && 1 + ((dimensions >>> 14) & 0x3fff) == height;
            }
            if (type == 0x414e4d46) { // ANMF: the source decoder reads the first decodable frame
                if (size < 16 || end != source.length) return false;
                end = body + (int) size;
                cursor = body + 16;
            } else {
                cursor = body + (int) (size + (size & 1));
            }
        }
        return false;
    }

    private static BufferedImage readAvif(byte[] source, int width, int height) throws Exception {
        // The source AVIF decoder has no metadata-only API. Preflight its ISO-BMFF
        // image size properties before invoking the same decoder as the folder reader.
        if (!new AvifDimensions(source, width, height).matches()) {
            throw rejected(Problem.TEXTURE, "missing or out-of-bounds local AVIF dimensions");
        }
        return new AvifDecoder().read(source);
    }

    private static final class AvifDimensions {
        private final ByteBuffer bytes;
        private final int width, height;
        private int boxes;
        private boolean match;

        AvifDimensions(byte[] source, int width, int height) {
            bytes = ByteBuffer.wrap(source);
            this.width = width;
            this.height = height;
        }

        boolean matches() {
            return scan(0, bytes.capacity(), 0) && match;
        }

        private boolean scan(int cursor, int end, int level) {
            while (cursor < end) {
                if (++boxes > 4096 || end - cursor < 8) return false;
                long size = Integer.toUnsignedLong(bytes.getInt(cursor));
                int type = bytes.getInt(cursor + 4);
                int header = 8;
                if (size == 1) {
                    if (end - cursor < 16) return false;
                    size = bytes.getLong(cursor + 8);
                    header = 16;
                } else if (size == 0) {
                    size = end - cursor;
                }
                if (size < header || size > end - cursor) return false;
                int limit = cursor + (int) size;
                int body = cursor + header;
                if (level == 0 && type == 0x6d657461) { // meta (FullBox)
                    if (limit - body < 4 || !scan(body + 4, limit, 1)) return false;
                } else if ((level == 1 && type == 0x69707270) || (level == 2 && type == 0x6970636f)) { // iprp/ipco
                    if (!scan(body, limit, level + 1)) return false;
                } else if (level == 3 && type == 0x69737065) { // ispe (FullBox)
                    if (limit - body < 12) return false;
                    int w = bytes.getInt(body + 4);
                    int h = bytes.getInt(body + 8);
                    if (w <= 0 || w > MAX_DIMENSION || h <= 0 || h > MAX_DIMENSION) return false;
                    if (w == width && h == height) match = true;
                }
                cursor = limit;
            }
            return true;
        }
    }

    private static int detectSourceFormat(byte[] source) {
        if (source.length >= 2 && source[0] == 'B' && source[1] == 'M') return 1;
        if (source.length >= 8 && (source[0] & 255) == 0x89 && source[1] == 'P' && source[2] == 'N' && source[3] == 'G') return 2;
        if (source.length >= 2 && (source[0] & 255) == 0xFF && (source[1] & 255) == 0xD8) return 3;
        if (source.length >= 12 && source[0] == 'R' && source[1] == 'I' && source[2] == 'F' && source[3] == 'F'
                && source[8] == 'W' && source[9] == 'E' && source[10] == 'B' && source[11] == 'P') return 4;
        if (source.length >= 12 && source[4] == 'f' && source[5] == 't' && source[6] == 'y' && source[7] == 'p') return 5;
        return 0;
    }
}
