package vorga.phazeclient.api.system.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;

/** Render-thread only. Keep world/entity occlusion, excluding the subsequent cosmetic pass. */
final class LabelDepth implements AutoCloseable {
    private GpuTexture copy;
    private GpuTextureView view;
    private GpuTexture capturedFrom;

    void beginFrame() { capturedFrom = null; }

    void capture(GpuTexture source) {
        if (source == null || source.isClosed() || capturedFrom == source) return;
        int width = source.getWidth(0), height = source.getHeight(0);
        if (width <= 0 || height <= 0 || (source.usage() & GpuTexture.USAGE_COPY_SRC) == 0) return;
        var device = RenderSystem.getDevice();
        if (view == null || view.isClosed() || copy.isClosed() || copy.getWidth(0) != width
                || copy.getHeight(0) != height || copy.getFormat() != source.getFormat()) {
            close();
            copy = device.createTexture("phaze/world label depth",
                    GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_RENDER_ATTACHMENT,
                    source.getFormat(), width, height, 1, 1);
            try { view = device.createTextureView(copy); }
            catch (RuntimeException | Error failure) {
                try { close(); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }
        device.createCommandEncoder().copyTextureToTexture(source, copy, 0, 0, 0, 0, 0, width, height);
        capturedFrom = source;
    }

    GpuTextureView forPass(GpuTextureView fallback) {
        return capturedFrom != null && fallback != null && capturedFrom == fallback.texture()
                && !capturedFrom.isClosed() && !view.isClosed() ? view : fallback;
    }

    @Override public void close() {
        GpuTextureView oldView = view;
        GpuTexture oldCopy = copy;
        capturedFrom = copy = null;
        view = null;
        try { if (oldView != null) oldView.close(); }
        finally { if (oldCopy != null) oldCopy.close(); }
    }
}
