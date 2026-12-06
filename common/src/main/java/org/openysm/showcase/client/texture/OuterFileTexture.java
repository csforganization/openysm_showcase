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
import org.openysm.showcase.internal.compat.oculus.ShadersTextureType;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;

public class OuterFileTexture extends AbstractTexture implements ITextureMap {
    private final byte[] data;
    private Map<ShadersTextureType, OuterFileTexture> suffixTextures = Reference2ReferenceMaps.emptyMap();

    public OuterFileTexture(byte[] data) {
        this.data = data;
    }

    /** Upload before registering, since TextureManager no longer loads arbitrary registered textures. */
    public void doLoad() {
        RenderSystem.assertOnRenderThread();
        if (texture != null) return;
        try (NativeImage image = NativeImage.read(new ByteArrayInputStream(data))) {
            upload(image);
        } catch (IOException invalidImage) {
            OpenYsmShowcase.LOGGER.warn("Invalid OpenYSM model texture, using a placeholder", invalidImage);
            try (NativeImage placeholder = new NativeImage(1, 1, false)) {
                placeholder.setPixel(0, 0, 0xffff00ff);
                upload(placeholder);
            }
        }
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
        } catch (RuntimeException e) {
            if (textureView != null) textureView.close();
            textureView = null;
            target.close();
            throw e;
        }
    }

    @Override
    public void close() {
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
