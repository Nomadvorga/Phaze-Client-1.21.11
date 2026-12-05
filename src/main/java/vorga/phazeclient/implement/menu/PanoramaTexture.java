package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;

/** Immutable external pixels: upload once, retain only the GPU texture across pack reloads. */
final class PanoramaTexture extends AbstractTexture {
    private PanoramaTexture(Identifier id, NativeImage image) {
        try {
            GpuDevice device = RenderSystem.getDevice();
            this.glTexture = device.createTexture(id::toString,
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    TextureFormat.RGBA8, image.getWidth(), image.getHeight(), 1, 1);
            this.glTextureView = device.createTextureView(this.glTexture);
            // Preserve NativeImageBackedTexture's preview sampling.
            this.sampler = RenderSystem.getSamplerCache().getRepeated(FilterMode.NEAREST);
            device.createCommandEncoder().writeToTexture(this.glTexture, image);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    /** Consumes the image on success and failure, including a failed constructor. */
    static PanoramaTexture upload(Identifier id, NativeImage image) {
        try (image) {
            RenderSystem.assertOnRenderThread();
            // 1.21.11 consumes NativeImage synchronously inside writeToTexture, like vanilla
            // CubemapTexture. No render-call queue or retained CPU copy is necessary.
            return new PanoramaTexture(id, image);
        }
    }
}
