package org.openysm.showcase.publication;

import org.openysm.showcase.publication.LookPackage.Problem;
import org.openysm.showcase.resource.ModelImageDecoder;

import java.awt.image.BufferedImage;
import java.io.DataOutputStream;
import java.io.IOException;

import static org.openysm.showcase.publication.LookPackage.rejected;

/** Normalizes local images for the public wire format. */
final class LookPackageTextures {
    private LookPackageTextures() {}

    static void writeRgba(DataOutputStream out, int width, int height, int format, byte[] source, int rgbaBytes) throws IOException {
        if (source == null || source.length == 0) throw rejected(Problem.TEXTURE, "missing texture pixels");
        if (format == -1) {
            if (source.length != rgbaBytes) throw rejected(Problem.TEXTURE, "RGBA texture length does not match its dimensions");
            out.write(source);
            return;
        }
        BufferedImage image;
        try {
            image = ModelImageDecoder.read(source, format, width, height);
        } catch (IOException e) {
            throw rejected(Problem.TEXTURE, e.getMessage());
        }
        byte[] rgba = new byte[width * 4];
        // NativeImage replicates the high gray sample byte, including at alpha zero.
        // BufferedImage.getRGB instead treats gray as linear light. Use the decoded
        // alpha band (including PNG tRNS), without retaining a second full raster.
        if ((format == 0 || format == 2) && source.length >= 33 && source[0] == (byte) 0x89
                && source[1] == 'P' && source[2] == 'N' && source[3] == 'G'
                && (source[24] == 8 || source[24] == 16) && (source[25] == 0 || source[25] == 4)) {
            var raster = image.getRaster();
            int shift = source[24] - 8;
            boolean alpha = image.getColorModel().hasAlpha();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = 4 * x;
                    byte gray = (byte) (raster.getSample(x, y, 0) >>> shift);
                    rgba[offset] = rgba[offset + 1] = rgba[offset + 2] = gray;
                    rgba[offset + 3] = alpha ? (byte) (raster.getSample(x, y, 1) >>> shift) : (byte) 255;
                }
                out.write(rgba);
            }
            return;
        }
        int[] argb = new int[width];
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

}
