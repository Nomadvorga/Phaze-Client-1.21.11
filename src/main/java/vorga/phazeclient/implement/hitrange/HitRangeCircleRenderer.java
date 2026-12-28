package vorga.phazeclient.implement.hitrange;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import vorga.phazeclient.implement.features.modules.overlay.HitRange;
import vorga.phazeclient.api.system.render.WorldOverlayRenderer;

public final class HitRangeCircleRenderer {
    private static final float FILLED_OUTLINE_Y_EPSILON = 0.0015F;

    private static int segments;
    private static float[] innerXZ, outerXZ;
    private static float[] transformedInner, transformedOuter;
    private static final Vector3f TRANSFORM_POINT = new Vector3f();

    static {
        computeAngles();
    }

    private HitRangeCircleRenderer() {
    }

    public static void drawCircle(MatrixStack matrices, PlayerEntityRenderState state, float modelOffsetY) {
        String name = colorName(state.playerName, state.displayName, state.id, HitRange.getInstance().randomColors.isValue());
        drawCircle(matrices, state.x, state.y, state.z, state.id, name, modelOffsetY);
    }

    static String colorName(Text playerName, Text displayName, int id, boolean randomColors) {
        if (!randomColors) return null;
        return playerName != null ? playerName.getString()
                : displayName != null ? displayName.getString() : Integer.toString(id);
    }

    public static void drawCircle(MatrixStack matrices, net.minecraft.client.render.VertexConsumerProvider consumers,
                                  PlayerEntityRenderState state) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        float modelOffsetY = player != null && state.id == player.getId() ? 0.0F
                : state.positionOffset != null ? (float) state.positionOffset.y : 0.0F;
        drawCircle(matrices, state, modelOffsetY);
    }

    public static void drawCircle(MatrixStack matrices, double x, double y, double z,
                                  int id, String name, float modelOffsetY) {
        if (!WorldOverlayRenderer.isRecording()) return;
        HitRange config = HitRange.getInstance();
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (player == null) {
            return;
        }

        int color = config.color.getColor();
        if (config.randomColors.isValue()) {
            color = name.hashCode() | 0xFF000000;
        } else if (
                config.colorWhenInRange.isValue()
                        && id != player.getId()
                        && isInRange(x, y, z, player.getX(), player.getY(), player.getZ(), config.radius.getValue())
        ) {
            color = config.inRangeColor.getColor();
        }

        float dy = config.height.getValue() - modelOffsetY;

        HitRange.Mode mode = config.mode();
        switch (mode) {
            case LINE -> {
                if ((color >>> 24) != 0) drawCircleLines(matrices, buffer(VertexFormat.DrawMode.DEBUG_LINES), dy, color);
            }
            case THICK -> {
                if ((color >>> 24) != 0) drawCircleQuad(matrices, buffer(VertexFormat.DrawMode.QUADS), dy, color);
            }
            case FILLED -> {
                int outline = outlineColor(color, config.outlineOpacity.getValue());
                BufferBuilder fill = (color >>> 24) != 0 ? buffer(VertexFormat.DrawMode.TRIANGLES) : null;
                BufferBuilder lines = (outline >>> 24) != 0 ? buffer(VertexFormat.DrawMode.DEBUG_LINES) : null;
                drawFilledCircle(matrices, fill, lines, dy, color, outline);
            }
        }
    }

    public static boolean isInRange(double x, double y, double z, double px, double py, double pz, double radius) {
        double dx = x - px, dy = y - py, dz = z - pz;
        return dx * dx + dy * dy + dz * dz < radius * radius;
    }

    static int outlineColor(int color, float opacity) {
        int outlineAlpha = MathHelper.clamp(Math.round(opacity * 255.0F), 0, 255);
        return (outlineAlpha << 24) | (color & 0x00FFFFFF);
    }

    private static ResolvedCircleColors resolveColors(HitRange config, HitRange.Mode mode, int color) {
        return new ResolvedCircleColors(color, mode == HitRange.Mode.FILLED
                ? outlineColor(color, config.outlineOpacity.getValue()) : color);
    }

    private static BufferBuilder buffer(VertexFormat.DrawMode mode) {
        return WorldOverlayRenderer.buffer(mode, VertexFormats.POSITION_COLOR, 1, true);
    }

    private static void drawCircleLines(MatrixStack matrices, BufferBuilder vertices, float dy, int argb) {
        Matrix4f positionMatrix = matrices.peek().getPositionMatrix();
        if ((positionMatrix.properties() & Matrix4f.PROPERTY_TRANSLATION) != 0) {
            float x = positionMatrix.m30(), y = dy + positionMatrix.m31(), z = positionMatrix.m32();
            float ax = innerXZ[0] + x, az = innerXZ[1] + z;
            for (int i = 0; i < segments; i++) {
                int next = (i + 1) * 2;
                float bx = innerXZ[next] + x, bz = innerXZ[next + 1] + z;
                vertices.vertex(ax, y, az).color(argb);
                vertices.vertex(bx, y, bz).color(argb);
                ax = bx; az = bz;
            }
            return;
        }

        transformPoints(positionMatrix, innerXZ, transformedInner, dy);
        for (int i = 0; i < segments; i++) {
            vertex(vertices, transformedInner, i * 3, argb);
            vertex(vertices, transformedInner, (i + 1) * 3, argb);
        }
    }

    private static void drawCircleQuad(MatrixStack matrices, BufferBuilder vertices, float dy, int argb) {
        Matrix4f positionMatrix = matrices.peek().getPositionMatrix();
        if ((positionMatrix.properties() & Matrix4f.PROPERTY_TRANSLATION) != 0) {
            float x = positionMatrix.m30(), y = dy + positionMatrix.m31(), z = positionMatrix.m32();
            for (int i = 0; i < segments; i++) {
                int a = i * 2, b = a + 2;
                translatedVertex(vertices, innerXZ, a, x, y, z, argb);
                translatedVertex(vertices, outerXZ, a, x, y, z, argb);
                translatedVertex(vertices, outerXZ, b, x, y, z, argb);
                translatedVertex(vertices, innerXZ, b, x, y, z, argb);
            }
            return;
        }

        transformPoints(positionMatrix, innerXZ, transformedInner, dy);
        transformPoints(positionMatrix, outerXZ, transformedOuter, dy);
        for (int i = 0; i < segments; i++) {
            int a = i * 3, b = a + 3;
            vertex(vertices, transformedInner, a, argb);
            vertex(vertices, transformedOuter, a, argb);
            vertex(vertices, transformedOuter, b, argb);
            vertex(vertices, transformedInner, b, argb);
        }
    }

    static void drawFilledCircle(MatrixStack matrices, BufferBuilder fill, BufferBuilder lines,
                                 float dy, int argb, int outline) {
        if (fill == null) {
            if (lines != null) drawCircleLines(matrices, lines, dy + FILLED_OUTLINE_Y_EPSILON, outline);
            return;
        }
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        if ((matrix.properties() & Matrix4f.PROPERTY_TRANSLATION) != 0) {
            translatedDisc(matrix, fill, lines, dy, argb, outline);
            return;
        }
        // A rotation can change all three coordinates of the raised outline.
        drawCircleTriangles(matrices, fill, dy, argb);
        if (lines != null) drawCircleLines(matrices, lines, dy + FILLED_OUTLINE_Y_EPSILON, outline);
    }

    private static void translatedDisc(Matrix4f matrix, BufferBuilder fill, BufferBuilder lines,
                                       float dy, int argb, int outline) {
        float x = matrix.m30(), y = dy + matrix.m31(), z = matrix.m32();
        float lineY = dy + FILLED_OUTLINE_Y_EPSILON + matrix.m31();
        float ax = innerXZ[0] + x, az = innerXZ[1] + z;
        for (int i = 0; i < segments; i++) {
            int next = (i + 1) * 2;
            float bx = innerXZ[next] + x, bz = innerXZ[next + 1] + z;
            fill.vertex(x, y, z).color(argb);
            fill.vertex(ax, y, az).color(argb);
            fill.vertex(bx, y, bz).color(argb);
            if (lines != null) {
                lines.vertex(ax, lineY, az).color(outline);
                lines.vertex(bx, lineY, bz).color(outline);
            }
            ax = bx; az = bz;
        }
    }

    private static void drawCircleTriangles(MatrixStack matrices, BufferBuilder vertices, float dy, int argb) {
        Matrix4f positionMatrix = matrices.peek().getPositionMatrix();
        if ((positionMatrix.properties() & Matrix4f.PROPERTY_TRANSLATION) != 0) {
            translatedDisc(positionMatrix, vertices, null, dy, argb, 0);
            return;
        }
        transformPoints(positionMatrix, innerXZ, transformedInner, dy);
        positionMatrix.transformPosition(0, dy, 0, TRANSFORM_POINT);
        float cx = TRANSFORM_POINT.x, cy = TRANSFORM_POINT.y, cz = TRANSFORM_POINT.z;
        for (int i = 0; i < segments; i++) {
            vertices.vertex(cx, cy, cz).color(argb);
            vertex(vertices, transformedInner, i * 3, argb);
            vertex(vertices, transformedInner, (i + 1) * 3, argb);
        }
    }

    private static void vertex(BufferBuilder vertices, float[] points, int offset, int argb) {
        vertices.vertex(points[offset], points[offset + 1], points[offset + 2]).color(argb);
    }

    private static void translatedVertex(BufferBuilder vertices, float[] xz, int offset, float x, float y, float z, int argb) {
        vertices.vertex(xz[offset] + x, y, xz[offset + 1] + z).color(argb);
    }

    private static void transformPoints(Matrix4f matrix, float[] xz, float[] xyz, float dy) {
        for (int i = 0; i < segments; i++) {
            matrix.transformPosition(xz[i * 2], dy, xz[i * 2 + 1], TRANSFORM_POINT);
            int offset = i * 3;
            xyz[offset] = TRANSFORM_POINT.x;
            xyz[offset + 1] = TRANSFORM_POINT.y;
            xyz[offset + 2] = TRANSFORM_POINT.z;
        }
        System.arraycopy(xyz, 0, xyz, segments * 3, 3);
    }

    public static void computeAngles() {
        HitRange config = HitRange.getInstance();

        segments = Math.max(3, config.circleSegments.getInt());
        innerXZ = new float[(segments + 1) * 2];
        outerXZ = new float[(segments + 1) * 2];
        transformedInner = new float[(segments + 1) * 3];
        transformedOuter = new float[(segments + 1) * 3];
        float radius = config.radius.getValue();
        HitRange.Mode mode = config.mode();

        if (mode == HitRange.Mode.THICK) {
            float thickness = Math.max(0.001f, config.thickness.getValue());
            for (int i = 0; i < segments; i++) {
                float angle = 2.0f * MathHelper.PI * ((float) i / segments);
                float inner = radius - (thickness / 2.0f);
                float outer = inner + thickness;

                float dx = inner * MathHelper.sin(angle);
                float dz = inner * MathHelper.cos(angle);

                float farDx = outer * MathHelper.sin(angle);
                float farDz = outer * MathHelper.cos(angle);

                innerXZ[i * 2] = dx;
                innerXZ[i * 2 + 1] = dz;
                outerXZ[i * 2] = farDx;
                outerXZ[i * 2 + 1] = farDz;
            }
        } else {
            for (int i = 0; i < segments; i++) {
                float angle = 2.0f * MathHelper.PI * ((float) i / segments);
                float dx = radius * MathHelper.sin(angle);
                float dz = radius * MathHelper.cos(angle);

                innerXZ[i * 2] = dx;
                innerXZ[i * 2 + 1] = dz;
            }
        }
        System.arraycopy(innerXZ, 0, innerXZ, segments * 2, 2);
        System.arraycopy(outerXZ, 0, outerXZ, segments * 2, 2);
    }

    private record ResolvedCircleColors(int fillArgb, int outlineArgb) {
    }
}
