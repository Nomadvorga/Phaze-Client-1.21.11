package vorga.phazeclient.api.system.hud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.ScreenRect;
import net.minecraft.client.gui.render.state.SimpleGuiElementRenderState;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.texture.TextureSetup;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

/** Solid antialiased contours join the vanilla GUI batch, including text and item ordering. */
public final class HudRoundedBackground {
    private HudRoundedBackground() {}

    public static void draw(DrawContext context, float x, float y, float width, float height, int color, float radius) {
        if (width <= 0 || height <= 0 || color >>> 24 == 0) return;
        Matrix3x2fc pose = context.getMatrices();
        MinecraftClient client = MinecraftClient.getInstance();
        float scale = client == null || client.getWindow() == null ? 1 : Math.max(1, client.getWindow().getScaleFactor());
        HudRoundedContour mesh = HudRoundedContour.get(width, height, radius,
                (float) Math.hypot(pose.m00(), pose.m01()) * scale, (float) Math.hypot(pose.m10(), pose.m11()) * scale);
        vorga.phazeclient.api.system.shape.batched.GuiBatch.use(context);
        context.state.addSimpleElement(new State(new Matrix3x2f(pose), context.scissorStack.peekLast(), x, y, color, mesh));
    }

    private record State(Matrix3x2fc pose, ScreenRect scissorArea, float x, float y, int color,
                         HudRoundedContour mesh) implements SimpleGuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.empty(); }
        @Override public ScreenRect bounds() {
            float margin = 1 / Math.min(mesh.scaleX, mesh.scaleY);
            int left = (int) Math.floor(x - margin), top = (int) Math.floor(y - margin);
            ScreenRect bounds = new ScreenRect(left, top, (int) Math.ceil(x + mesh.width + margin) - left,
                    (int) Math.ceil(y + mesh.height + margin) - top).transformEachVertex(pose);
            return scissorArea == null ? bounds : bounds.intersection(scissorArea);
        }
        @Override public void setupVertices(VertexConsumer vertices) {
            for (int i = 0; i < mesh.points() - 1; i++) {
                float x0 = mesh.innerX(i), x1 = mesh.innerX(i + 1), y0 = mesh.innerY(i), y1 = mesh.innerY(i + 1);
                vertex(vertices, x0, y0, color); vertex(vertices, x0, mesh.height - y0, color);
                vertex(vertices, x1, mesh.height - y1, color); vertex(vertices, x1, y1, color);
                edge(vertices, x0, y0, x1, y1, mesh.outerX(i), mesh.outerY(i), mesh.outerX(i + 1), mesh.outerY(i + 1));
                edge(vertices, x1, mesh.height - y1, x0, mesh.height - y0,
                        mesh.outerX(i + 1), mesh.height - mesh.outerY(i + 1), mesh.outerX(i), mesh.height - mesh.outerY(i));
                if (i == 0) edge(vertices, x0, mesh.height - y0, x0, y0, mesh.outerX(i), mesh.height - y0, mesh.outerX(i), y0);
                if (i == mesh.points() - 2) edge(vertices, x1, y1, x1, mesh.height - y1,
                        mesh.outerX(i + 1), y1, mesh.outerX(i + 1), mesh.height - y1);
            }
        }
        private void edge(VertexConsumer vertices, float ax, float ay, float bx, float by, float ox, float oy, float px, float py) {
            vertex(vertices, ax, ay, color); vertex(vertices, bx, by, color);
            vertex(vertices, px, py, color & 0x00FFFFFF); vertex(vertices, ox, oy, color & 0x00FFFFFF);
        }
        private void vertex(VertexConsumer vertices, float vx, float vy, int tint) { vertices.vertex(pose, x + vx, y + vy).color(tint); }
    }
}
