package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.UniformType;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import vorga.phazeclient.api.system.draw.GpuDraw;
import vorga.phazeclient.api.system.draw.GuiProjection;
import vorga.phazeclient.api.system.draw.ScreenBlit;

import java.util.List;

final class HudBlit {
    private static final RenderPipeline CROPPED = RenderPipeline.builder()
            .withLocation(Identifier.of("phaze", "pipeline/hud_blit"))
            .withVertexShader(Identifier.of("minecraft", "core/position_tex_color"))
            .withFragmentShader(Identifier.of("minecraft", "core/position_tex_color"))
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withSampler("Sampler0")
            .withVertexFormat(VertexFormats.POSITION_TEXTURE_COLOR, VertexFormat.DrawMode.QUADS)
            .withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withCull(false)
            .build();

    private HudBlit() {}

    private static void enqueue(DrawContext context, SimpleGuiElementRenderState replay) {
        context.createNewRootLayer();
        context.state.addSimpleElement(replay);
        context.createNewRootLayer();
    }

    // Regions are immutable snapshots. The projection spans framebufferSize / scale,
    // including the fractional last GUI pixel on odd windows.
    static Replay prepareReplay(Replay previous, Framebuffer source, List<HudBlurPlanner.Rect> regions, int scale) {
        var view = source.getColorAttachmentView();
        var sampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST);
        int width = source.textureWidth, height = source.textureHeight;
        if (previous != null && previous.regions == regions && previous.scale == scale
                && previous.width == width && previous.height == height
                && previous.textureSetup.texure0() == view && previous.textureSetup.sampler0() == sampler) return previous;
        return new Replay(TextureSetup.of(view, sampler), new ScreenRect(0, 0, Math.ceilDiv(width, scale),
                Math.ceilDiv(height, scale)), regions, width, height, scale);
    }

    record Replay(TextureSetup textureSetup, ScreenRect bounds, List<HudBlurPlanner.Rect> regions,
                  int width, int height, float scale) implements SimpleGuiElementRenderState {
        void queue(DrawContext context) {
            if (regions != null && regions.isEmpty()) return;
            enqueue(context, this);
        }

        @Override public ScreenRect scissorArea() { return null; }
        @Override public RenderPipeline pipeline() { return CROPPED; }
        @Override public void setupVertices(VertexConsumer out) {
            if (regions == null) quad(out, 0, 0, width, height);
            else for (int i = 0; i < regions.size(); i++) {
                var r = regions.get(i);
                quad(out, r.x(), r.y(), r.x() + r.width(), r.y() + r.height());
            }
        }
        private void quad(VertexConsumer out, float l, float t, float r, float b) {
            out.vertex(l / scale, t / scale, 0).texture(l / width, 1 - t / height).color(-1);
            out.vertex(l / scale, b / scale, 0).texture(l / width, 1 - b / height).color(-1);
            out.vertex(r / scale, b / scale, 0).texture(r / width, 1 - b / height).color(-1);
            out.vertex(r / scale, t / scale, 0).texture(r / width, 1 - t / height).color(-1);
        }
    }

    static Transformed prepareTransformed(Transformed previous, Framebuffer source, FilterMode filter, int guiScale,
                                          HudCachedTransform captured, float x, float y, float scale) {
        var view = source.getColorAttachmentView();
        var sampler = RenderSystem.getSamplerCache().get(filter);
        int width = source.textureWidth, height = source.textureHeight;
        if (previous != null && previous.captured == captured && previous.x == x && previous.y == y
                && previous.scale == scale && previous.guiScale == guiScale
                && previous.textureSetup.texure0() == view && previous.textureSetup.sampler0() == sampler) return previous;
        ScreenRect bounds = new ScreenRect(0, 0, Math.ceilDiv(width, guiScale), Math.ceilDiv(height, guiScale));
        return new Transformed(TextureSetup.of(view, sampler), bounds, width, height, guiScale, captured, x, y, scale);
    }

    // Immutable because the GUI queue owns the submission until its root layer is drawn.
    record Transformed(TextureSetup textureSetup, ScreenRect bounds, int width, int height, int guiScale,
                       HudCachedTransform captured, float x, float y, float scale) implements SimpleGuiElementRenderState {
        void queue(DrawContext context) { enqueue(context, this); }
        @Override public ScreenRect scissorArea() { return null; }
        @Override public RenderPipeline pipeline() { return CROPPED; }
        @Override public void setupVertices(VertexConsumer out) {
            transformedQuad(out, width, height, guiScale, captured, x, y, scale);
        }
    }

    private static void transformedQuad(VertexConsumer out, int width, int height, int guiScale,
                                        HudCachedTransform captured, float x, float y, float scale) {
        float left = captured.mapX(captured.left(), x, scale) / guiScale;
        float right = captured.mapX(captured.right(), x, scale) / guiScale;
        float top = captured.mapY(captured.top(), y, scale) / guiScale;
        float bottom = captured.mapY(captured.bottom(), y, scale) / guiScale;
        float u0 = captured.left() / (float) width, u1 = captured.right() / (float) width;
        float v0 = 1 - captured.top() / (float) height, v1 = 1 - captured.bottom() / (float) height;
        out.vertex(left, top, 0).texture(u0, v0).color(-1);
        out.vertex(left, bottom, 0).texture(u0, v1).color(-1);
        out.vertex(right, bottom, 0).texture(u1, v1).color(-1);
        out.vertex(right, top, 0).texture(u1, v0).color(-1);
    }

    static boolean draw(Framebuffer source, FilterMode filter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (source == null || mc == null || mc.getWindow() == null) return false;
        int width = mc.getWindow().getFramebufferWidth();
        int height = mc.getWindow().getFramebufferHeight();
        if (width <= 0 || height <= 0) return false;
        try (Render2DState state = Render2DState.capture()) {
            try {
                compose(source, filter);
                return true;
            } catch (RuntimeException | Error failure) {
                Render2DBuffers.discardImmediate();
                throw failure;
            }
        }
    }

    static boolean drawTransformed(Framebuffer source, HudCachedTransform captured, float x, float y, float scale, FilterMode filter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (source == null || captured == null || mc == null || mc.getWindow() == null
                || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(scale) || scale <= 0) return false;
        int width = mc.getWindow().getFramebufferWidth(), height = mc.getWindow().getFramebufferHeight();
        if (width <= 0 || height <= 0 || source.textureWidth <= 0 || source.textureHeight <= 0) return false;
        try (Render2DState state = Render2DState.capture()) {
            try (GuiProjection.TargetSize ignored = GuiProjection.targetSize(width, height)) {
                GuiProjection.begin();
                try {
                    BufferBuilder builder = Render2DBuffers.begin(VertexFormats.POSITION_TEXTURE_COLOR);
                    try {
                        transformedQuad(builder, source.textureWidth, source.textureHeight, 1, captured, x, y, scale);
                        try (BuiltBuffer built = builder.end()) {
                            GpuDraw.draw(CROPPED, built, "Sampler0", source.getColorAttachmentView(),
                                    filter == null ? FilterMode.NEAREST : filter, GuiProjection.guiModelView(new Matrix4f()));
                        }
                    } catch (RuntimeException | Error failure) {
                        Render2DBuffers.discardImmediate();
                        throw failure;
                    }
                    return true;
                } finally {
                    GuiProjection.end();
                }
            }
        }
    }

    private static void compose(Framebuffer source, FilterMode filter) {
        ScreenBlit.blitOverMain(source, filter);
    }
}
