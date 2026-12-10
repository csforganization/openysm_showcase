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

}
