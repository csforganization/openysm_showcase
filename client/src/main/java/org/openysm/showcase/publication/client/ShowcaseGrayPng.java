package org.openysm.showcase.publication.client;

import org.openysm.showcase.resource.ModelImageDecoder;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;

import java.io.IOException;
import java.util.function.Consumer;

/** Preserve NativeImage's gray samples when projecting a private upload snapshot to LOOK v5. */
final class ShowcaseGrayPng {
    private ShowcaseGrayPng() {}

    static void project(RawYsmModel model, int unpackedLimit) {
        // Never expand an over-budget snapshot or hide its original encoded size from LOOK.
        // Leave invalid and unusually large mixed inputs to the unchanged package validator.
        var budget = new Budget();
        visit(model, texture -> {
            budget.count(texture.width, texture.height, texture.imageFormat, texture.data);
            for (var layer : texture.subTextures) budget.count(layer.width, layer.height, layer.imageFormat, layer.data);
        });
        if (!budget.hasGray || budget.pixels > 16L * 1024 * 1024 || budget.pixels * 4 > unpackedLimit
                || Math.max(budget.source, budget.projected) > 96L * 1024 * 1024) return;
        visit(model, texture -> {
            byte[] base = rgba(texture.width, texture.height, texture.imageFormat, texture.data);
            if (base != null) {
                texture.data = base;
                texture.imageFormat = -1;
            }
            for (var layer : texture.subTextures) {
                byte[] pixels = rgba(layer.width, layer.height, layer.imageFormat, layer.data);
                if (pixels != null) {
                    layer.data = pixels;
                    layer.imageFormat = -1;
                }
            }
        });
    }

    private static void visit(RawYsmModel model, Consumer<RawTexture> visitor) {
        model.mainEntity.textures.values().forEach(visitor);
        for (var sub : model.vehicles) sub.textures.values().forEach(visitor);
        for (var sub : model.projectiles) sub.textures.values().forEach(visitor);
    }

    private static final class Budget {
        long source, projected, pixels;
        boolean hasGray;

        void count(int width, int height, int format, byte[] data) {
            if (width < 1 || height < 1 || width > ModelImageDecoder.MAX_DIMENSION || height > ModelImageDecoder.MAX_DIMENSION) {
                pixels = Integer.MAX_VALUE;
                return;
            }
            long area = (long) width * height;
            pixels += area;
            if (data == null) return;
            boolean gray = grayPng(format, data);
            hasGray |= gray;
            source += data.length;
            projected += gray ? 4 * area : data.length;
        }
    }

    // Cheap IHDR filter only; the bounded shared decoder still validates format and dimensions.
    private static boolean grayPng(int format, byte[] data) {
        return (format == 0 || format == 2) && data.length >= 33 && data[0] == (byte) 0x89
                && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
                && (data[24] == 8 || data[24] == 16) && (data[25] == 0 || data[25] == 4);
    }

    private static byte[] rgba(int width, int height, int format, byte[] data) {
        if (data == null || !grayPng(format, data)) return null;
        try {
            var image = ModelImageDecoder.read(data, format, width, height);
            // getRGB treats gray as linear light. NativeImage instead replicates the high byte,
            // including for transparent pixels. Use the decoded alpha band for tRNS as well.
            var raster = image.getRaster();
            int shift = data[24] - 8;
            boolean alpha = image.getColorModel().hasAlpha();
            byte[] result = new byte[width * height * 4];
            int offset = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    byte gray = (byte) (raster.getSample(x, y, 0) >>> shift);
                    result[offset++] = gray;
                    result[offset++] = gray;
                    result[offset++] = gray;
                    result[offset++] = alpha ? (byte) (raster.getSample(x, y, 1) >>> shift) : (byte) 255;
                }
            }
            return result;
        } catch (IOException invalid) {
            return null; // Keep the original input so LOOK reports its normal TEXTURE rejection.
        }
    }
}
