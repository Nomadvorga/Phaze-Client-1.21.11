package vorga.phazeclient.api.system.font.msdf;

import com.mojang.blaze3d.textures.GpuTextureView;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

/**
 * Deferred MSDF text and icons join rectangles/images in the single {@link GuiBatch} stream.
 * Clip and text effects belong to each quad; foreign draws and capture boundaries drain the stream.
 */
public final class MsdfBatch {
    private static boolean enabled = true;
    private static boolean flushing;

    private MsdfBatch() {}

    public static boolean isEnabled() { return enabled; }

    public static boolean canDefer() {
        return enabled && !flushing && BatchedRectangle.isBatching();
    }

    public static void setEnabled(boolean value) {
        if (enabled && !value) flush();
        enabled = value;
    }

    /** One string's glyphs. Outline, fadeout and label fade are copied into each primitive. */
    static GuiBatch.Run begin(GpuTextureView view, float range, float thickness, float smoothness,
                              MsdfRenderer.TextEffects effects, float textX) {
        return GuiBatch.msdf(view, range, thickness, smoothness, effects, textX);
    }

    /** Icon quads use one of eight retained native texture/sampler slots. */
    public static GuiBatch.Run beginIcon(GpuTextureView view, float range, float thickness, float smoothness) {
        if (!Float.isFinite(range) || !Float.isFinite(thickness) || !Float.isFinite(smoothness)) {
            throw new IllegalArgumentException("MSDF icon parameters must be finite");
        }
        return GuiBatch.msdf(view, range, thickness, smoothness, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F);
    }

    public static void flush() {
        if (flushing) return;
        flushing = true;
        try {
            // This submits rectangles and images as well as text. A stream/pipeline failure must
            // reach the caller; the old MSDF-only fallback would silently lose those primitives.
            GuiBatch.flushMsdf();
        } finally {
            flushing = false;
        }
    }

    public static void discard() {
        GuiBatch.discardMsdf();
    }

    public static void cleanup() {
        discard();
    }
}
