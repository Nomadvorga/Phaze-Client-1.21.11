package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.systems.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.TexturedQuadGuiElementRenderState;
import net.minecraft.client.gui.render.state.special.EntityGuiElementRenderState;
import net.minecraft.client.render.ProjectionMatrix2;
import net.minecraft.client.render.Tessellator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.client.util.math.MatrixStack;

import java.util.function.Consumer;
import org.joml.Matrix4f;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.hud.HudPassState;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

/** Retains the native entity raster separately from vanilla's shared special-element target. */
public final class CosmeticPlayerPreviewRenderer implements AutoCloseable {
    private static CosmeticPlayerPreviewRenderer active;
    private final CosmeticPreviewCache<RasterKey, Target> cache = new CosmeticPreviewCache<>();
    private ProjectionMatrix2 projection;
    private long resources = Long.MIN_VALUE;

    /** Hot path: one native premultiplied blit, without entering GuiRenderer's entity preparation. */
    public static boolean replay(EntityGuiElementRenderState state, int guiScale) {
        CosmeticPlayerPreviewRenderer renderer = active;
        if (renderer == null || renderer.resources != CosmeticPreviewResources.revision()) return false;
        PreviewMarker marker = (PreviewMarker) state.renderState();
        CosmeticPreviewFrame frame = marker.phaze$previewFrame();
        if (frame == null || !frame.isOpen()) return false;
        Target target = renderer.cache.current(frame, (state.x2() - state.x1()) * guiScale,
                (state.y2() - state.y1()) * guiScale);
        if (target == null || renderer.cache.needsRender(RasterKey.of(frame.revision(), state, guiScale))) return false;
        GuiBatch.flush();
        try (HudPassState ignored = HudPassState.capture()) {
            var clip = state.scissorArea();
            if (clip != null) {
                RenderSystem.enableScissorForRenderTypeDraws(clip.getLeft() * guiScale,
                        MinecraftClient.getInstance().getWindow().getFramebufferHeight() - clip.getBottom() * guiScale,
                        clip.width() * guiScale, clip.height() * guiScale);
            }
            var pipeline = RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA;
            var buffer = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, pipeline.getVertexFormat());
            int color = premultipliedWhite(marker.phaze$previewAlpha());
            // playerPreviewState has already applied the menu matrix. Apply it exactly once.
            Matrix4f identity = new Matrix4f();
            buffer.vertex(identity, state.x1(), state.y1(), 0).texture(0, 1).color(color);
            buffer.vertex(identity, state.x1(), state.y2(), 0).texture(0, 0).color(color);
            buffer.vertex(identity, state.x2(), state.y2(), 0).texture(1, 0).color(color);
            buffer.vertex(identity, state.x2(), state.y1(), 0).texture(1, 1).color(color);
            try (var built = buffer.end()) {
                GuiProjection.begin();
                try {
                    GpuDraw.draw(pipeline, built, "Sampler0", target.colorView, FilterMode.NEAREST,
                            GuiProjection.guiModelView(identity));
                } finally { GuiProjection.end(); }
            }
        }
        frame.composited();
        return true;
    }

    public void render(EntityGuiElementRenderState state, GuiRenderState guiState, int guiScale,
                       Consumer<MatrixStack> nativeDraw) {
        PreviewMarker marker = (PreviewMarker) state.renderState();
        CosmeticPreviewFrame frame = marker.phaze$previewFrame();
        if (frame == null || !frame.isOpen()) return;
        int width = (state.x2() - state.x1()) * guiScale;
        int height = (state.y2() - state.y1()) * guiScale;
        if (width <= 0 || height <= 0) return;
        if (active != this) {
            if (active != null) active.close();
            active = this;
        }
        long nextResources = CosmeticPreviewResources.revision();
        if (resources != nextResources) {
            cache.close();
            resources = nextResources;
        }
        Target target = cache.acquire(frame, width, height, Target::new);
        RasterKey key = RasterKey.of(frame.revision(), state, guiScale);
        if (cache.needsRender(key)) {
            if (projection == null) projection = new ProjectionMatrix2("PIP - phaze player", -1000, 1000, true);
            float alpha = marker.phaze$previewAlpha();
            try (HudPassState ignored = HudPassState.capture()) {
                RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                        target.color, 0, target.depth, 1);
                RenderSystem.setProjectionMatrix(projection.set(width, height), ProjectionType.ORTHOGRAPHIC);
                RenderSystem.outputColorTextureOverride = target.colorView;
                RenderSystem.outputDepthTextureOverride = target.depthView;
                // Fade belongs to the final quad, including cosmetic layers; never bake it twice.
                marker.phaze$previewAlpha(1);
                CosmeticGuiElementRenderer.rasteriseUnclipped(() -> {
                    MatrixStack matrices = new MatrixStack();
                    matrices.translate(width * 0.5F, height * 0.5F, 0);
                    float scale = state.scale() * guiScale;
                    matrices.scale(scale, scale, -scale);
                    nativeDraw.accept(matrices);
                });
                cache.rendered(key);
                frame.rasterised();
            } catch (RuntimeException | Error failure) {
                cache.close();
                throw failure;
            } finally {
                marker.phaze$previewAlpha(alpha);
            }
        }
        guiState.addSimpleElementToCurrentLayer(new TexturedQuadGuiElementRenderState(
                RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
                TextureSetup.of(target.colorView, RenderSystem.getSamplerCache().getRepeated(FilterMode.NEAREST)),
                state.pose(), state.x1(), state.y1(), state.x2(), state.y2(),
                0, 1, 1, 0, premultipliedWhite(marker.phaze$previewAlpha()), state.scissorArea()));
        frame.composited();
    }

    public static void release(CosmeticPreviewFrame frame) {
        if (active != null && active.cache.release(frame)) active.close();
    }

    @Override public void close() {
        cache.close();
        if (projection != null) {
            projection.close();
            projection = null;
        }
        if (active == this) active = null;
    }

    private static int premultipliedWhite(float alpha) {
        int channel = Math.round(Math.max(0, Math.min(1, alpha)) * 255);
        return channel * 0x01010101;
    }

    record RasterKey(long revision, float scale, float tx, float ty, float tz,
                     float rx, float ry, float rz, float rw,
                     float cx, float cy, float cz, float cw) {
        static RasterKey of(long revision, EntityGuiElementRenderState state, int guiScale) {
            var t = state.translation();
            var r = state.rotation();
            var c = state.overrideCameraAngle();
            return new RasterKey(revision, state.scale() * guiScale, t.x, t.y, t.z, r.x, r.y, r.z, r.w,
                    c == null ? 0 : c.x, c == null ? 0 : c.y, c == null ? 0 : c.z, c == null ? 1 : c.w);
        }
    }

    private static final class Target implements AutoCloseable {
        private GpuTexture color, depth;
        private GpuTextureView colorView, depthView;

        Target(int width, int height) {
            try {
                var device = RenderSystem.getDevice();
                color = device.createTexture(() -> "Phaze player preview", 12, TextureFormat.RGBA8, width, height, 1, 1);
                colorView = device.createTextureView(color);
                depth = device.createTexture(() -> "Phaze player preview depth", 8, TextureFormat.DEPTH32, width, height, 1, 1);
                depthView = device.createTextureView(depth);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        @Override public void close() {
            if (colorView != null) { colorView.close(); colorView = null; }
            if (depthView != null) { depthView.close(); depthView = null; }
            if (color != null) { color.close(); color = null; }
            if (depth != null) { depth.close(); depth = null; }
        }
    }
}
