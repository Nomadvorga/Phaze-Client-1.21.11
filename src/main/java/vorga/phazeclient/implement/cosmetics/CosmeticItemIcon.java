package vorga.phazeclient.implement.cosmetics;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.gui.render.state.TexturedQuadGuiElementRenderState;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.item.KeyedItemRenderState;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2f;

public final class CosmeticItemIcon extends KeyedItemRenderState {
    private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET)
            .withLocation(Identifier.of("phaze", "pipeline/cosmetic_item_icon"))
            .withVertexShader(Identifier.ofVanilla("core/position_tex_color"))
            .withFragmentShader(Identifier.of("phaze", "core/cosmetic_item_icon"))
            .withSampler("Sampler0").withVertexFormat(VertexFormats.POSITION_TEXTURE_COLOR, VertexFormat.DrawMode.QUADS)
            .withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).build();

    private final int color;

    private CosmeticItemIcon(float saturation, float alpha) {
        color = Math.round(Math.clamp(alpha, 0, 1) * 255) << 24
                | Math.round(Math.clamp(saturation, 0, 1) * 255) << 16;
    }

    public static void draw(DrawContext context, ItemStack stack, int x, int y, float saturation, float alpha) {
        if (stack.isEmpty() || alpha <= 0) return;
        MinecraftClient client = MinecraftClient.getInstance();
        CosmeticItemIcon model = new CosmeticItemIcon(saturation, alpha);
        client.getItemModelManager().clearAndUpdate(model, stack, ItemDisplayContext.GUI,
                client.world, client.player, 0);
        context.state.addItem(new ItemGuiElementRenderState(stack.getItem().getName().getString(),
                new Matrix3x2f(context.getMatrices()), model, x, y, context.scissorStack.peekLast()));
    }

    public TexturedQuadGuiElementRenderState quad(TexturedQuadGuiElementRenderState source) {
        return new TexturedQuadGuiElementRenderState(PIPELINE, source.textureSetup(), source.pose(),
                source.x1(), source.y1(), source.x2(), source.y2(), source.u1(), source.u2(), source.v1(), source.v2(),
                color, source.scissorArea(), source.bounds());
    }
}
