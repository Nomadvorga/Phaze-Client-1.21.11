package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;

public final class BatchedHudBuffer {
    public static final BatchedHudBuffer INSTANCE = new BatchedHudBuffer();

    private static final int CLEAR_ARGB = 0x00000000;

    private SimpleFramebuffer fbo;
    private final HudBlitMesh blitMesh = new HudBlitMesh();
    private HudBlit.Replay replay;
    private boolean hasBlitRegions;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private boolean dirty = true;
    private boolean eventDriven;

    private boolean hasContent;
    private Framebuffer realMainFramebuffer;
    private HudCapture capture;
    private final HudAnimationRefreshClock refreshClock = new HudAnimationRefreshClock();

    private BatchedHudBuffer() {
    }

    /** Static labels in the world publish changes directly. Never suppress resize or recovery. */
    public void setEventDriven(boolean value) {
        if (eventDriven == value) return;
        eventDriven = value;
        if (!value) refreshClock.reset();
    }

    /** The last panel disappeared. Keep GPU storage available for the next frame with panels. */
    public void discardContent() {
        replay = null;
        hasContent = false;
        hasBlitRegions = false;
        realMainFramebuffer = null;
        eventDriven = false;
        refreshClock.reset();
        dirty = true;
    }

    public void invalidate() {
        dirty = true;
    }

    public boolean hasContent() {
        return hasContent;
    }

    public SimpleFramebuffer getActiveCaptureFramebuffer() {
        return HudBuffer.activeCaptureFramebuffer == fbo ? fbo : null;
    }

    public Framebuffer getRealMainFramebuffer() {
        return realMainFramebuffer;
    }

    public boolean shouldRefresh(boolean force, long frameNanos) {
        MinecraftClient client = MinecraftClient.getInstance();
        boolean resized = client != null && client.getWindow() != null
                && (lastWidth != client.getWindow().getFramebufferWidth()
                || lastHeight != client.getWindow().getFramebufferHeight());
        if (force || dirty || !hasContent || resized) {
            return true;
        }
        return !eventDriven && refreshClock.due(frameNanos);
    }

    public boolean shouldRefresh(boolean force) {
        return shouldRefresh(force, System.nanoTime());
    }

    public boolean ensureFramebuffer() {
        try (Render2DState state = Render2DState.capture()) {
            return ensureFramebufferInternal();
        }
    }

    private boolean ensureFramebufferInternal() {
        RenderSystem.assertOnRenderThread();
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getWindow() == null) {
            return false;
        }
        int w = mc.getWindow().getFramebufferWidth();
        int h = mc.getWindow().getFramebufferHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }

        if (fbo == null || w != lastWidth || h != lastHeight) {
            if (capture != null && !capture.isClosed())
                throw new IllegalStateException("Cannot resize a capturing HUD framebuffer");
            replay = null;
            if (fbo != null) {

                if (HudBuffer.activeCaptureFramebuffer == fbo) {
                    HudBuffer.restoreCaptureTarget(-1, null);
                }
                fbo.delete();
                fbo = null;
            }

            fbo = new SimpleFramebuffer("phaze/batched_hud", w, h, true);
            blitMesh.close();
            lastWidth = w;
            lastHeight = h;
            hasContent = false;
            dirty = true;
        }
        return true;
    }

    private boolean capturing;

    public boolean isCaptureActive() {
        return capturing && capture != null && !capture.isClosed();
    }

    public void beginCapture() {
        openCapture();
    }

    public void beginCapture(long frameNanos) {
        openCapture(frameNanos);
    }

    public HudCapture openCapture(long frameNanos) {
        if (capture != null && capture.isClosed()) {
            capture = null;
            capturing = false;
            hasContent = false;
            dirty = true;
        }
        if (capturing) throw new IllegalStateException("Batched HUD is already capturing");
        HudPassState state = HudPassState.capture();
        try {
            if (!ensureFramebufferInternal()) {
                state.close();
                return null;
            }
            MinecraftClient mc = MinecraftClient.getInstance();
            if (HudBuffer.activeCaptureTarget < 0) realMainFramebuffer = mc != null ? mc.getFramebuffer() : null;
            clear();
            hasBlitRegions = false;
            capture = HudCapture.attach(state, fbo, successful -> {
                capture = null;
                capturing = false;
                hasContent = successful && fbo != null;
                dirty = !hasContent;
                if (hasContent) {
                    refreshClock.captured(frameNanos);
                }
            });
            capturing = true;
            return capture;
        } catch (RuntimeException | Error failure) {
            if (capture == null || capture.isClosed()) {
                try { state.close(); } catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            }
            throw failure;
        }
    }

    private void clear() {
        clearFbo();
    }

    private void clearFbo() {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        if (fbo.getDepthAttachment() != null) {
            encoder.clearColorAndDepthTextures(
                    fbo.getColorAttachment(), CLEAR_ARGB,
                    fbo.getDepthAttachment(), 1.0);
        } else {
            encoder.clearColorTexture(fbo.getColorAttachment(), CLEAR_ARGB);
        }
    }

    public HudCapture openCapture() {
        return openCapture(System.nanoTime());
    }

    public void endCapture() {
        if (capture == null) return;
        capture.commit();
        endCapture(true);
    }

    public void endCapture(boolean successful) {
        // The completion callback publishes both validity and the deadline after GL state restoration.
        // It is shared by explicit end, try-with-resources and abortThrough.
        if (capture != null) capture.close(successful);
    }

    public void blit() { blit(null); }

    public void blit(DrawContext shared) {
        if (fbo == null || !hasContent) {
            return;
        }

        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.getFramebuffer() == null) {
            return;
        }

        if (shared != null && fbo.textureWidth == mc.getWindow().getFramebufferWidth()
                && fbo.textureHeight == mc.getWindow().getFramebufferHeight()) {
            replay = HudBlit.prepareReplay(replay, fbo, hasBlitRegions ? blitMesh.regions() : null, mc.getWindow().getScaleFactor());
            replay.queue(shared);
            return;
        }
        if (hasBlitRegions) blitMesh.draw(fbo, com.mojang.blaze3d.textures.FilterMode.NEAREST);
        else HudBlit.draw(fbo, com.mojang.blaze3d.textures.FilterMode.NEAREST);
    }

    public void setBlitRegions(java.util.List<HudBlurPlanner.Rect> regions) {
        if (!isCaptureActive()) throw new IllegalStateException("HUD coverage must match an active capture");
        if (regions.size() == 1 && regions.getFirst().x() == 0 && regions.getFirst().y() == 0
                && regions.getFirst().width() == lastWidth && regions.getFirst().height() == lastHeight) {
            hasBlitRegions = false;
            return;
        }
        blitMesh.update(lastWidth, lastHeight, regions);
        hasBlitRegions = true;
    }

    public void cleanup() {
        RenderSystem.assertOnRenderThread();
        if (capturing) {
            HudCapture.abortThrough(capture);
            endCapture(false);
        }

        if (HudBuffer.activeCaptureFramebuffer == fbo) {
            HudBuffer.activeCaptureFramebuffer = null;
            HudBuffer.activeCaptureTarget = -1;
        }
        if (fbo != null) {
            fbo.delete();
            fbo = null;
        }
        discardContent();
        lastWidth = -1;
        lastHeight = -1;
        blitMesh.close();
    }
}
