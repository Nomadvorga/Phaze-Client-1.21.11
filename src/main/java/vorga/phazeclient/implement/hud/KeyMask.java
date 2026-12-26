package vorga.phazeclient.implement.hud;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;

/** One quad per active geometric effect, including at fractional key sizes. */
record KeyMask(Matrix3x2f pose, ScreenRect scissorArea, ScreenRect bounds, float width, float height,
               int shape, int progress, int color) implements SimpleGuiElementRenderState {
    private static final Identifier SHADER = Identifier.of("phaze", "core/key_mask");
    private static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION).add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0).add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2).build();
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
            .withLocation(Identifier.of("phaze", "pipeline/key_mask"))
            .withVertexShader(SHADER).withFragmentShader(SHADER)
            .withVertexFormat(FORMAT, VertexFormat.DrawMode.QUADS).withBlend(BlendFunction.TRANSLUCENT)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false).build();

    static void draw(DrawContext context, float w, float h, int shape, float progress, int color) {
        if ((color >>> 24) == 0) return;
        var pose = new Matrix3x2f(context.getMatrices());
        var box = new ScreenRect(0, 0, (int) Math.ceil(w), (int) Math.ceil(h)).transformEachVertex(pose);
        var clip = context.scissorStack.peekLast();
        if (clip != null && (box = clip.intersection(box)) == null) return;
        context.state.addSimpleElement(new KeyMask(pose, clip, box, w, h, shape, Math.round(progress * 32000), color));
    }

    @Override public RenderPipeline pipeline() { return PIPELINE; }
    @Override public TextureSetup textureSetup() { return TextureSetup.empty(); }
    @Override public void setupVertices(VertexConsumer out) {
        vertex(out, 0, 0);
        vertex(out, 0, 1);
        vertex(out, 1, 1);
        vertex(out, 1, 0);
    }

    private void vertex(VertexConsumer out, int x, int y) {
        out.vertex(pose, x * width, y * height).color(color).texture(x, y)
                .overlay(Math.round(width * 2), Math.round(height * 2)).light(shape, progress);
    }
}
