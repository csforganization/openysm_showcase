package org.openysm.showcase.client.texture;

import org.openysm.showcase.OpenYsmShowcase;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.util.PngInfo;
import org.openysm.showcase.internal.compat.oculus.ShadersTextureType;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;

public class OuterFileTexture extends AbstractTexture implements ITextureMap {
    // At most 16 MiB of retained RGBA per background job. Leave small icons and unusual local images on the existing path.
    private static final int MIN_BACKGROUND_PIXELS = 1024 * 1024;
    private static final int MAX_BACKGROUND_PIXELS = 2048 * 2048;

    private final byte[] data;
    private final boolean backgroundDecode;
    private volatile boolean uploaded;
    private Map<ShadersTextureType, OuterFileTexture> suffixTextures = Reference2ReferenceMaps.emptyMap();

    public OuterFileTexture(byte[] data) {
        this.data = data;
        this.backgroundDecode = shouldDecodeInBackground(data);
    }

    private static boolean shouldDecodeInBackground(byte[] data) {
        try {
            var png = PngInfo.fromBytes(data);
            long pixels = (long) png.width() * png.height();
            return png.width() > 0 && png.height() > 0
                    && pixels >= MIN_BACKGROUND_PIXELS && pixels <= MAX_BACKGROUND_PIXELS;
        } catch (IOException ignored) {
            return false; // Decode and retain the existing placeholder behavior when the texture is used.
        }
    }

    public boolean needsBackgroundDecode() {
        return backgroundDecode && !uploaded;
    }

    /** CPU-only; the caller owns the returned pixels. */
    public NativeImage decode() {
        try {
            return NativeImage.read(new ByteArrayInputStream(data));
        } catch (IOException invalidImage) {
            OpenYsmShowcase.LOGGER.warn("Invalid OpenYSM model texture, using a placeholder", invalidImage);
            NativeImage placeholder = new NativeImage(1, 1, false);
            placeholder.setPixel(0, 0, 0xffff00ff);
            return placeholder;
        }
    }

    /** Upload before registering, since TextureManager no longer loads arbitrary registered textures. */
    public void doLoad() {
        RenderSystem.assertOnRenderThread();
        if (texture != null) return;
        try (NativeImage image = decode()) {
            loadDecoded(image);
        }
    }

    /** GPU-only. The caller closes the image even if upload fails. */
    public void loadDecoded(NativeImage image) {
        RenderSystem.assertOnRenderThread();
        if (texture == null) upload(image);
    }

    private void upload(NativeImage image) {
        var device = RenderSystem.getDevice();
        var target = device.createTexture("OpenYSM model texture", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                GpuFormat.RGBA8_UNORM, image.getWidth(), image.getHeight(), 1, 1);
        try {
            device.createCommandEncoder().writeToTexture(target, image);
            textureView = device.createTextureView(target);
            sampler = RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
            texture = target;
            uploaded = true;
        } catch (RuntimeException e) {
            if (textureView != null) textureView.close();
            textureView = null;
            target.close();
            throw e;
        }
    }

    @Override
    public void close() {
        uploaded = false;
        super.close();
        texture = null;
        textureView = null;
    }

    public void setSuffixTextures(Map<ShadersTextureType, OuterFileTexture> map) {
        this.suffixTextures = Reference2ReferenceMaps.unmodifiable(new Reference2ReferenceOpenHashMap<>(map));
    }

    public Map<ShadersTextureType, ? extends AbstractTexture> getSuffixTextures() {
        return this.suffixTextures;
    }
}
