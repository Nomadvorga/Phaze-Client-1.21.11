package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.font.glyph.GlyphMap;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.api.system.snapshot.CardSnapshotCache;
import vorga.phazeclient.core.ReloadSteps;

public final class HudRenderLifecycle {
    private HudRenderLifecycle() {}

    /** Forget the last world even when there is no next frame. Retain reusable GUI storage and fonts. */
    public static void releaseWorld() {
        RenderSystem.assertOnRenderThread();
        ReloadSteps.run(
                GuiBatch::discard,
                HudBuffer::abortAllCaptures,
                () -> CardSnapshotCache.endCapture(false),
                () -> BatchedHudBuffer.INSTANCE.discardContent(),
                () -> Blur.INSTANCE.endCachedFrame(),
                () -> Blur.INSTANCE.invalidateHudKawaseCachePublic(),
                WorldOverlayRenderer::clear,
                HudBuffer::resetCaptureTarget);
    }

    /** Resource reload and client stop both retire the entire generation of GPU objects. */
    public static void cleanup() {
        RenderSystem.assertOnRenderThread();
        ReloadSteps.run(
                // Stop producers and unwind nested redirects before deleting their attachments.
                GuiBatch::discard,
                HudBuffer::abortAllCaptures,
                CardSnapshotCache::clearAll,
                HudBuffer::cleanupAll,
                () -> BatchedHudBuffer.INSTANCE.cleanup(),
                () -> Blur.INSTANCE.cleanup(),
                WorldOverlayRenderer::clear,
                // Text, projection and geometry share the GUI stream. Close the stream last.
                MsdfRenderer::close,
                GlyphMap::clearAll,
                GuiProjection::close,
                BatchedRectangle::cleanup,
                Render2DBuffers::cleanup,
                HudRoundedContour::cleanup,
                HudBuffer::resetCaptureTarget,
                GuiBatch::close);
    }
}
