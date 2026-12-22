package vorga.phazeclient.api.system.font.msdf;

import com.mojang.blaze3d.textures.GpuTextureView;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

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

    static GuiBatch.Run begin(GpuTextureView view, float range, float thickness, float smoothness,
                              MsdfRenderer.TextEffects effects, float textX) {
        return GuiBatch.msdf(view, range, thickness, smoothness, effects, textX);
    }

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
