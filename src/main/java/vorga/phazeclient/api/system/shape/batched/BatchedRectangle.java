package vorga.phazeclient.api.system.shape.batched;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.joml.Vector4i;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.base.util.color.ColorUtil;
import vorga.phazeclient.base.util.render.GuiMatrix;

/** Scope/lifecycle facade for the mixed native GUI stream. */
public final class BatchedRectangle {
    private static int scopeDepth;
    private static boolean enabled = true;
    private static float renderTargetFbHeightOverride = -1;
    private static final Vector3f SCRATCH_BASE_POS = new Vector3f(), SCRATCH_SIZE = new Vector3f();
    private static final Vector4f SCRATCH_RADIUS = new Vector4f();

    private BatchedRectangle() {}

    public static void beginScope() { if (enabled || scopeDepth > 0) scopeDepth++; }
    public static void endScope() {
        if (scopeDepth > 0 && --scopeDepth == 0) {
            vorga.phazeclient.api.system.font.msdf.MsdfBatch.flush();
        }
    }
    public static boolean isBatching() { return scopeDepth > 0; }
    public static void setEnabled(boolean value) { if (enabled && !value) flush(); enabled = value; }
    public static void flushIfBatching() {
        if (isBatching()) vorga.phazeclient.api.system.font.msdf.MsdfBatch.flush();
    }
    public static void flush() { if (!GuiBatch.isFlushing()) NativeGuiStream.flush(); }

    public static void setRenderTargetFbHeight(float height) {
        if (renderTargetFbHeightOverride != height) flushIfBatching();
        renderTargetFbHeightOverride = height;
    }
    public static void restoreRenderTargetFbHeight(float height) { renderTargetFbHeightOverride = height; }
    public static void clearRenderTargetFbHeight() { setRenderTargetFbHeight(-1); }
    public static float getRenderTargetFbHeightOverride() { return renderTargetFbHeightOverride; }
    public static float getActiveFbHeight() {
        if (renderTargetFbHeightOverride > 0) return renderTargetFbHeightOverride;
        MinecraftClient client = MinecraftClient.getInstance();
        return client == null || client.getWindow() == null ? 0 : client.getWindow().getFramebufferHeight();
    }

    public static void submit(ShapeProperties shape) {
        RenderSystem.assertOnRenderThread();
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        float scale = (float) client.getWindow().getScaleFactor();
        Matrix4f matrix = GuiMatrix.mat4(shape.getMatrix());
        Vector3f basePos = matrix.transformPosition(shape.getX(), shape.getY(), 0, SCRATCH_BASE_POS).mul(scale);
        Vector3f sizeVec = matrix.getScale(SCRATCH_SIZE).mul(scale);
        float width = shape.getWidth() * sizeVec.x, height = shape.getHeight() * sizeVec.y;
        Vector4f radius = SCRATCH_RADIUS.set(shape.getRound()).mul(sizeVec.y);
        float softness = Math.max(0, shape.getSoftness());
        // AA is measured in framebuffer pixels, even for zero softness/downscaled menus.
        float pixelScale = Math.max(1.0E-4F, Math.min(Math.abs(sizeVec.x), Math.abs(sizeVec.y)));
        float geometryPad = Math.max(softness, Math.max(1, softness) / pixelScale);
        float alpha = vorga.phazeclient.api.system.draw.PhazeAlpha.get();
        Vector4i colors = shape.getColor();
        try {
            NativeGuiStream.rect(matrix, shape.getX() - geometryPad / 2, shape.getY() - geometryPad / 2,
                    shape.getWidth() + geometryPad, shape.getHeight() + geometryPad,
                    ColorUtil.multAlpha(colors.y, alpha), ColorUtil.multAlpha(colors.w, alpha),
                    ColorUtil.multAlpha(colors.x, alpha), ColorUtil.multAlpha(colors.z, alpha),
                    basePos.x, getActiveFbHeight() - height - basePos.y, width, height,
                    radius.x, radius.y, radius.z, radius.w, shape.getThickness(), softness,
                    ColorUtil.multAlpha(shape.getOutlineColor(), alpha));
            if (!isBatching()) flush();
        } catch (RuntimeException | Error failure) { discardPending(); throw failure; }
    }

    public static void discardPending() { NativeGuiStream.discard(); }
    public static void cleanup() { discardPending(); scopeDepth = 0; renderTargetFbHeightOverride = -1; }
}
