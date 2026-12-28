package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import vorga.phazeclient.core.ReloadSteps;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.font.msdf.MsdfRenderer;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.api.system.snapshot.CardSnapshotCache;

public final class HudRenderLifecycle {
    private HudRenderLifecycle() {}

    public static void cleanup() {
        RenderSystem.assertOnRenderThread();
        ReloadSteps.run(
                GuiBatch::discard,
                HudBuffer::abortAllCaptures,
                CardSnapshotCache::clearAll,
                HudBuffer::cleanupAll,
                BatchedHudBuffer.INSTANCE::cleanup,
                Blur.INSTANCE::cleanup,
                WorldOverlayRenderer::clear,
                MsdfRenderer::close,
                vorga.phazeclient.api.system.font.glyph.GlyphMap::clearAll,
                GuiProjection::close,
                BatchedRectangle::cleanup,
                Render2DBuffers::cleanup,
                HudRoundedContour::cleanup,
                HudBuffer::resetCaptureTarget,
                GuiBatch::close);
    }
}
