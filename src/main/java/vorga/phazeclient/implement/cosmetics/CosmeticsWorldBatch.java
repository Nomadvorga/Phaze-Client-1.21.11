package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.BufferAllocator;
import java.util.LinkedHashMap;

/** One stream per material, shared by every visible player in this world pass. */
final class CosmeticsWorldBatch implements VertexConsumerProvider {
    private final LinkedHashMap<RenderLayer, BufferAllocator> layers = new LinkedHashMap<>();
    private BufferAllocator fallback;
    private VertexConsumerProvider.Immediate buffers;
    private boolean dirty;
    private final boolean ordered;

    CosmeticsWorldBatch() { this(false); }
    CosmeticsWorldBatch(boolean ordered) { this.ordered = ordered; }

    void beforeGpu() {
        if (ordered) draw();
    }

    @Override public VertexConsumer getBuffer(RenderLayer layer) {
        if (ordered) CosmeticsGpuRenderer.draw(true);
        if (buffers == null) {
            fallback = new BufferAllocator(256);
            buffers = ordered ? VertexConsumerProvider.immediate(fallback) : VertexConsumerProvider.immediate(layers, fallback);
        }
        if (!ordered) layers.computeIfAbsent(layer, ignored -> new BufferAllocator(4096));
        dirty = true;
        return buffers.getBuffer(layer);
    }

    void draw() {
        if (!dirty) return;
        dirty = false;
        buffers.draw();
    }

    void clear() {
        dirty = false;
        buffers = null;
        layers.values().forEach(BufferAllocator::close);
        layers.clear();
        if (fallback != null) fallback.close();
        fallback = null;
    }
}
