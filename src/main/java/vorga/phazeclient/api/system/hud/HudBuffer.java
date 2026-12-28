package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;

public class HudBuffer {
    private static final java.util.Set<HudBuffer> BUFFERS = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private HudCapture capture;

    public HudBuffer() { this(0); }

    public HudBuffer(int textureFilter) {
        this.textureFilter = textureFilter;
        BUFFERS.add(this);
    }

    private static final int CLEAR_ARGB = 0x00000000;

    public static final int CAPTURE_ACTIVE = 1;

    public static volatile int activeCaptureTarget = -1;

    public static volatile Framebuffer activeCaptureFramebuffer = null;

    private final int textureFilter;

    private SimpleFramebuffer framebuffer;
    private HudBlit.Transformed replay;
    private boolean hasContent = false;
    private int lastScreenWidth = 0;
    private int lastScreenHeight = 0;

    public static Framebuffer getActiveCaptureFramebuffer() {
        return activeCaptureTarget >= 0 ? activeCaptureFramebuffer : null;
    }

    public static void restoreCaptureTarget(int target, Framebuffer framebuffer) {
        if (activeCaptureTarget == target && activeCaptureFramebuffer == framebuffer) return;
        vorga.phazeclient.api.system.font.msdf.MsdfBatch.flush();
        activeCaptureTarget = target;
        activeCaptureFramebuffer = framebuffer;
    }

    public void beginCapture() {
        openCapture();
    }

    public HudCapture openCapture() {
        RenderSystem.assertOnRenderThread();
        if (capture != null && capture.isClosed()) { capture = null; invalidate(); }
        if (capture != null) throw new IllegalStateException("HUD buffer is already capturing");
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getWindow() == null) return null;
        int width = mc.getWindow().getFramebufferWidth();
        int height = mc.getWindow().getFramebufferHeight();
        if (width <= 0 || height <= 0) return null;

        HudPassState state = HudPassState.capture();
        try {
            if (framebuffer == null || lastScreenWidth != width || lastScreenHeight != height) {
                replay = null;
                if (framebuffer != null) {
                    framebuffer.delete();
                    framebuffer = null;
                }
                framebuffer = new SimpleFramebuffer("phaze/hud_buffer", width, height, true);
                lastScreenWidth = width;
                lastScreenHeight = height;
                hasContent = false;
            }
            clear();
            capture = HudCapture.attach(state, framebuffer, successful -> {
                capture = null;
                hasContent = successful;
            });
            return capture;
        } catch (RuntimeException | Error failure) {
            if (capture == null) {
                try { state.close(); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    public void endCapture() {
        if (capture == null) return;
        capture.commit();
        endCapture(true);
    }

    public void endCapture(boolean successful) {
        // The completion callback publishes validity after GL state restoration.
        // It is shared by explicit end, try-with-resources and abortThrough.
        if (capture != null) capture.close(successful);
    }

    public void bindCaptureTarget() {
        if (framebuffer != null) {
            restoreCaptureTarget(CAPTURE_ACTIVE, framebuffer);
        }
    }

    private void clear() {
        clearCaptureTarget();
    }

    private void clearCaptureTarget() {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        if (framebuffer.getDepthAttachment() != null) {
            encoder.clearColorAndDepthTextures(
                    framebuffer.getColorAttachment(), CLEAR_ARGB,
                    framebuffer.getDepthAttachment(), 1.0);
        } else {
            encoder.clearColorTexture(framebuffer.getColorAttachment(), CLEAR_ARGB);
        }
    }

    public boolean hasContent() {
        return hasContent;
    }

    public boolean drawCached() {
        if (framebuffer == null || !hasContent) {
            return false;
        }
        return HudBlit.draw(framebuffer, samplerFilter());
    }

    public boolean drawCached(HudCachedTransform captured, float x, float y, float scale) {
        return framebuffer != null && hasContent && captured != null
                && HudBlit.drawTransformed(framebuffer, captured, x, y, scale, samplerFilter());
    }

    /** A queued replay requires the same main GUI projection and attachment size as the shared batch. */
    public boolean queueCached(DrawContext context, HudCachedTransform captured, float x, float y, float scale) {
        if (framebuffer == null || !hasContent || captured == null || !Float.isFinite(x) || !Float.isFinite(y)
                || !Float.isFinite(scale) || scale <= 0) return false;
        var window = MinecraftClient.getInstance().getWindow();
        if (lastScreenWidth != window.getFramebufferWidth() || lastScreenHeight != window.getFramebufferHeight()) return false;
        replay = HudBlit.prepareTransformed(replay, framebuffer, samplerFilter(), window.getScaleFactor(), captured, x, y, scale);
        replay.queue(context);
        return true;
    }

    private FilterMode samplerFilter() {
        return textureFilter == 9729 || textureFilter == 1 ? FilterMode.LINEAR : FilterMode.NEAREST;
    }

    public void invalidate() {
        replay = null;
        hasContent = false;
    }

    public void cleanup() {
        RenderSystem.assertOnRenderThread();
        if (capture != null) {
            HudCapture.abortThrough(capture);
            capture = null;
        }
        if (activeCaptureFramebuffer == framebuffer) {
            restoreCaptureTarget(-1, null);
        }
        if (framebuffer != null) {
            framebuffer.delete();
            framebuffer = null;
        }
        invalidate();
        lastScreenWidth = lastScreenHeight = 0;
    }

    public static void abortAllCaptures() {
        try { HudCapture.abortAll(); }
        finally {
            for (HudBuffer buffer : BUFFERS) {
                if (buffer.capture != null) buffer.invalidate();
                buffer.capture = null;
            }
        }
    }

    public static void cleanupAll() {
        for (HudBuffer buffer : java.util.List.copyOf(BUFFERS)) buffer.cleanup();
    }

    public static void resetCaptureTarget() {
        restoreCaptureTarget(-1, null);
    }
}
