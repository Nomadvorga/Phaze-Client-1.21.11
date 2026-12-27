package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import vorga.phazeclient.api.system.draw.PhazeAlpha;
import vorga.phazeclient.api.system.shape.batched.GuiBatch;

public final class HudBlurBackground {
    private static final VertexFormatElement RADII = element(), CONFIG = element(), TARGET = element(), STYLE = element();
    private static final VertexFormat FULL_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR)
            .add("BlurRadii", RADII)
            .add("BlurConfig", CONFIG).add("BlurTarget", TARGET).add("PanelStyle", STYLE).build();
    private static final VertexFormat COMPACT_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0).add("BlurConfig", CONFIG).add("PanelStyle", STYLE).build();
    private static final VertexFormat SOLID_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("BlurConfig", CONFIG).add("PanelStyle", STYLE).build();
    private static final RenderPipeline FULL = pipeline("hud_blur_gui", FULL_FORMAT);
    private static final RenderPipeline COMPACT = pipeline("hud_blur_compact", COMPACT_FORMAT);
    private static final RenderPipeline SOLID = pipeline("hud_panel_gui", SOLID_FORMAT);

    private static RenderPipeline pipeline(String name, VertexFormat format) {
        var builder = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
                .withLocation(Identifier.of("phaze", "pipeline/" + name))
                .withVertexShader(Identifier.of("phaze", "core/hud_blur_gui"))
                .withFragmentShader(Identifier.of("phaze", "core/blur"))
                .withShaderDefine("PHAZE_GUI_BLUR")
                .withVertexFormat(format, VertexFormat.DrawMode.QUADS).withBlend(BlendFunction.TRANSLUCENT)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false);
        if (format != FULL_FORMAT) builder.withShaderDefine("PHAZE_GUI_COMPACT");
        if (format == SOLID_FORMAT) builder.withShaderDefine("PHAZE_GUI_SOLID");
        else builder.withSampler("Sampler0").withSampler("Sampler1");
        return builder.build();
    }

    private HudBlurBackground() {}

    private static VertexFormatElement element() {
        for (int id = 7; id < 32; id++) if (VertexFormatElement.byId(id) == null)
            return VertexFormatElement.register(id, 0, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, 4);
        throw new IllegalStateException("No vertex attribute slot for HUD blur");
    }

    public static void draw(DrawContext context, Matrix3x2fc pose, ScreenRect scissor,
                            float x, float y, float width, float height, int color,
                            Vector4f radius, float sizeX, float sizeY, float softness, float blurRadius, int mode,
                            float padX, float padY, float localPadX, float localPadY,
                            GpuTextureView blurred, GpuTextureView original, int targetWidth, int targetHeight) {
        draw(context, pose, scissor, x, y, width, height, color, radius, sizeX, sizeY, softness, blurRadius,
                mode, padX, padY, localPadX, localPadY, blurred, original, targetWidth, targetHeight, 0, 0, 0);
    }

    public static void draw(DrawContext context, Matrix3x2fc pose, ScreenRect scissor,
                            float x, float y, float width, float height, int color,
                            Vector4f radius, float sizeX, float sizeY, float softness, float blurRadius, int mode,
                            float padX, float padY, float localPadX, float localPadY,
                            GpuTextureView blurred, GpuTextureView original, int targetWidth, int targetHeight,
                            int fillColor, int borderColor, float borderThickness) {
        var sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        var textures = TextureSetup.of(blurred, sampler, mode == 5 ? original : blurred, sampler);
        GuiBatch.use(context);
        var snapshot = new Matrix3x2f(pose);
        float left = x - localPadX, top = y - localPadY;
        float w = width + 2 * localPadX, h = height + 2 * localPadY;
        // The mask clamps softness to at least one pixel. Preserve custom masks verbatim.
        boolean compact = softness <= 1 && padX == 0.5f && padY == 0.5f
                && radius.x == radius.y && radius.x == radius.z && radius.x == radius.w;
        context.state.addSimpleElement(new State(compact ? COMPACT : FULL, snapshot, scissor, textures,
                panelBounds(snapshot, scissor, left, top, w, h), left, top, w, h, color,
                radius.x, radius.y, radius.z, radius.w, sizeX, sizeY, softness, blurRadius, mode,
                padX, padY, targetWidth, targetHeight, fillColor, borderColor, borderThickness));
    }

    /** A single GUI element keeps even a subpixel stroke in the same layer as its fill. */
    public static void drawSolid(DrawContext context, float x, float y, float width, float height,
                                 int fill, int border, float thickness, float radius) {
        Matrix3x2fc pose = context.getMatrices();
        float guiScale = Math.max(1, MinecraftClient.getInstance().getWindow().getScaleFactor());
        float sx = guiScale * (float) Math.hypot(pose.m00(), pose.m01());
        float sy = guiScale * (float) Math.hypot(pose.m10(), pose.m11());
        if (!(sx > 0 && sy > 0)) return;
        float px = 0.5f / sx, py = 0.5f / sy;
        float r = radius * sy;
        GuiBatch.use(context);
        var snapshot = new Matrix3x2f(pose);
        var scissor = context.scissorStack.peekLast();
        float left = x - px, top = y - py, w = width + 2 * px, h = height + 2 * py;
        context.state.addSimpleElement(new State(SOLID, snapshot, scissor, TextureSetup.empty(),
                panelBounds(snapshot, scissor, left, top, w, h), left, top, w, h, 0, r, r, r, r, width * sx, height * sy,
                1, 0, 0, 0.5f, 0.5f, 0, 0, PhazeAlpha.tint(fill), PhazeAlpha.tint(border), thickness * sy));
    }

    // Layer intersection tests revisit earlier elements, so transform the padded quad only once.
    private static ScreenRect panelBounds(Matrix3x2fc pose, ScreenRect scissor, float x, float y, float width, float height) {
        int left = (int) Math.floor(x), top = (int) Math.floor(y);
        ScreenRect result = new ScreenRect(left, top, (int) Math.ceil(x + width) - left,
                (int) Math.ceil(y + height) - top).transformEachVertex(pose);
        return scissor == null ? result : result.intersection(scissor);
    }

    private record State(RenderPipeline pipeline, Matrix3x2fc pose, ScreenRect scissorArea, TextureSetup textureSetup, ScreenRect bounds,
                         float x, float y, float width, float height, int color,
                         float r0, float r1, float r2, float r3, float sizeX, float sizeY,
                         float softness, float blurRadius, int mode, float padX, float padY,
                         int targetWidth, int targetHeight, int fill, int border,
                         float thickness) implements SimpleGuiElementRenderState {
        @Override public void setupVertices(VertexConsumer consumer) {
            BufferBuilder vertices = (BufferBuilder) consumer;
            // PanelStyle.z is an exact integer in a float. Bits 0..15 are the two alphas,
            // 16..19 the kernel, 20..21 the UV corner. Independent of base vertex and quad sorting.
            int flags = (mode << 16) | ((fill >>> 24) << 8) | (border >>> 24);
            vertex(vertices, x, y, flags);
            vertex(vertices, x, y + height, flags | (2 << 20));
            vertex(vertices, x + width, y + height, flags | (3 << 20));
            vertex(vertices, x + width, y, flags | (1 << 20));
        }
        private void vertex(BufferBuilder vertices, float x, float y, int flags) {
            vertices.vertex(pose, x, y);
            if (pipeline != SOLID) vertices.color(color);
            if (pipeline == FULL) {
                write(vertices.beginElement(RADII), r0, r1, r2, r3);
                write(vertices.beginElement(CONFIG), sizeX, sizeY, softness, blurRadius);
                write(vertices.beginElement(TARGET), targetWidth, targetHeight, padX, padY);
            } else {
                if (pipeline == COMPACT) vertices.texture(targetWidth, targetHeight);
                write(vertices.beginElement(CONFIG), sizeX, sizeY, r0, blurRadius);
            }
            write(vertices.beginElement(STYLE), fill & 0xFFFFFF, border & 0xFFFFFF, flags, thickness);
        }
    }

    private static void write(long address, float a, float b, float c, float d) {
        MemoryUtil.memPutFloat(address, a); MemoryUtil.memPutFloat(address + 4, b);
        MemoryUtil.memPutFloat(address + 8, c); MemoryUtil.memPutFloat(address + 12, d);
    }
}
