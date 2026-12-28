package vorga.phazeclient.implement.menu;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;

final class PanoramaTexture extends AbstractTexture {
    private PanoramaTexture(Identifier id, NativeImage image) {
        try {
            GpuDevice device = RenderSystem.getDevice();
            this.glTexture = device.createTexture(id::toString,
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    TextureFormat.RGBA8, image.getWidth(), image.getHeight(), 1, 1);
            this.glTextureView = device.createTextureView(this.glTexture);
            this.sampler = RenderSystem.getSamplerCache().getRepeated(FilterMode.NEAREST);
            device.createCommandEncoder().writeToTexture(this.glTexture, image);
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    boolean isUploaded() {
        return glTexture != null && !glTexture.isClosed();
    }

    static PanoramaTexture upload(Identifier id, NativeImage image) {
        try (image) {
            return uploadBorrowed(id, image);
        }
    }

    /** PanoramaJobs owns these pixels until its release callback, including a skipped or failed upload. */
    static PanoramaTexture uploadBorrowed(Identifier id, NativeImage image) {
        RenderSystem.assertOnRenderThread();
        return new PanoramaTexture(id, image);
    }
}
