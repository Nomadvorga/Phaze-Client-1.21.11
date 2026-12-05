package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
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

/** The original blur kernel with per-quad parameters, ordered by the native GUI renderer. */
public final class HudBlurBackground {
    private static final VertexFormatElement RADII = element(), CONFIG = element(), TARGET = element();
    private static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0).add("BlurRadii", RADII)
            .add("BlurConfig", CONFIG).add("BlurTarget", TARGET).build();
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
            .withLocation(Identifier.of("phaze", "pipeline/hud_blur_gui"))
            .withVertexShader(Identifier.of("phaze", "core/hud_blur_gui"))
            .withFragmentShader(Identifier.of("phaze", "core/blur"))
            .withShaderDefine("PHAZE_GUI_BLUR")
            .withSampler("Sampler0").withSampler("Sampler1")
            .withVertexFormat(FORMAT, VertexFormat.DrawMode.QUADS).withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false).build();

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
        var sampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR);
        var textures = TextureSetup.of(blurred, sampler, mode == 5 ? original : blurred, sampler);
        vorga.phazeclient.api.system.shape.batched.GuiBatch.use(context);
        context.state.addSimpleElement(new State(new Matrix3x2f(pose), scissor, textures,
                x - localPadX, y - localPadY, width + 2 * localPadX, height + 2 * localPadY, color,
                radius.x, radius.y, radius.z, radius.w, sizeX, sizeY, softness, blurRadius, mode,
                padX, padY, targetWidth, targetHeight));
    }

    private record State(Matrix3x2fc pose, ScreenRect scissorArea, TextureSetup textureSetup,
                         float x, float y, float width, float height, int color,
                         float r0, float r1, float r2, float r3, float sizeX, float sizeY,
                         float softness, float blurRadius, int mode, float padX, float padY,
                         int targetWidth, int targetHeight) implements SimpleGuiElementRenderState {
        @Override public RenderPipeline pipeline() { return PIPELINE; }
        @Override public ScreenRect bounds() {
            int left = (int) Math.floor(x), top = (int) Math.floor(y);
            ScreenRect result = new ScreenRect(left, top, (int) Math.ceil(x + width) - left,
                    (int) Math.ceil(y + height) - top).transformEachVertex(pose);
            return scissorArea == null ? result : result.intersection(scissorArea);
        }
        @Override public void setupVertices(VertexConsumer consumer) {
            BufferBuilder vertices = (BufferBuilder) consumer;
            vertex(vertices, x, y, 0, 0); vertex(vertices, x, y + height, 0, 1);
            vertex(vertices, x + width, y + height, 1, 1); vertex(vertices, x + width, y, 1, 0);
        }
        private void vertex(BufferBuilder vertices, float x, float y, float u, float v) {
            vertices.vertex(pose, x, y).color(color).texture(u + mode * 2, v);
            write(vertices.beginElement(RADII), r0, r1, r2, r3);
            write(vertices.beginElement(CONFIG), sizeX, sizeY, softness, blurRadius);
            write(vertices.beginElement(TARGET), targetWidth, targetHeight, padX, padY);
        }
    }

    private static void write(long address, float a, float b, float c, float d) {
        MemoryUtil.memPutFloat(address, a); MemoryUtil.memPutFloat(address + 4, b);
        MemoryUtil.memPutFloat(address + 8, c); MemoryUtil.memPutFloat(address + 12, d);
    }
}
