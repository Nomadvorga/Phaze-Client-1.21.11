package vorga.phazeclient.api.system.render;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.lang.reflect.Field;

/** Compare the real buffered hitbox path against the former camera offset and per-edge normalization. */
public final class BoxGeometryChecks {
    // Bit 0 selects max X, bit 1 max Y and bit 2 max Z.
    private static final int[] FACES = {0, 1, 5, 4, 2, 6, 7, 3, 0, 2, 3, 1, 4, 5, 7, 6, 0, 4, 6, 2, 1, 3, 7, 5};
    private static final int[] EDGES = {0, 1, 1, 5, 5, 4, 4, 0, 2, 3, 3, 7, 7, 6, 6, 2, 0, 2, 1, 3, 5, 7, 4, 6};
    private static int checks;

    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.createGameVersion();
        net.minecraft.Bootstrap.initialize();
        Field recording = WorldOverlayRenderer.class.getDeclaredField("recording");
        recording.setAccessible(true);
        if (recording.getBoolean(null)) throw new AssertionError("expected isolated render state");
        for (double origin : new double[]{0, 29_999_990.375, -29_999_990.625}) {
            Vec3d camera = new Vec3d(origin - 3.125, 65.875, -origin + 4.25);
            for (float extent : new float[]{0, 0.00001F, 0.3F}) {
                Box box = new Box(origin - extent, 64, -origin - extent, origin + extent, 65.8, -origin + extent);
                for (boolean transformed : new boolean[]{false, true}) {
                    for (int preset = 0; preset < 3; preset++) {
                        recording.setBoolean(null, true);
                        try {
                            compare(box, camera, transformed, preset);
                        } finally {
                            WorldOverlayRenderer.clear();
                        }
                    }
                }
            }
        }
        System.out.println("BoxGeometryChecks: " + checks + " checks passed");
    }

    private static void compare(Box box, Vec3d camera, boolean transformed, int preset) {
        Box local = box.offset(-camera.x, -camera.y, -camera.z);
        int color = switch (preset) { case 0 -> 0xFF1282FE; case 1 -> 0x6340C012; default -> 0x00000102; };
        float opacity = preset * 0.5F, width = preset * 2.375F;
        MatrixStack matrices = new MatrixStack();
        if (transformed) {
            matrices.translate(0.375F, -1.25F, 12.625F);
            matrices.multiplyPositionMatrix(new Matrix4f().rotateXYZ(0.42F, -0.38F, 0.13F));
            Render3DUtil.drawBox(matrices, local, color, opacity, width, true);
        } else {
            Render3DUtil.drawBox(box, camera, color, opacity, width, true);
        }
        BufferBuilder fill = WorldOverlayRenderer.buffer(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR, 1, true);
        BufferBuilder edges = WorldOverlayRenderer.buffer(VertexFormat.DrawMode.LINES,
                VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH, Math.max(1, width), true);
        float[][] corners = new float[8][3];
        for (int i = 0; i < 8; i++) {
            corners[i][0] = (float) ((i & 1) == 0 ? local.minX : local.maxX);
            corners[i][1] = (float) ((i & 2) == 0 ? local.minY : local.maxY);
            corners[i][2] = (float) ((i & 4) == 0 ? local.minZ : local.maxZ);
        }
        Matrix4f matrix = matrices.peek().getPositionMatrix();
        float r = (color >> 16 & 255) / 255F, g = (color >> 8 & 255) / 255F, b = (color & 255) / 255F;
        try (BufferAllocator allocator = new BufferAllocator(4096)) {
            BufferBuilder oldFill = new BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            if (opacity > 0) for (int corner : FACES) {
                float[] p = corners[corner];
                oldFill.vertex(matrix, p[0], p[1], p[2]).color(r, g, b, opacity);
            }
            try (BuiltBuffer expected = oldFill.endNullable(); BuiltBuffer actual = fill.endNullable()) {
                check(opacity == 0 ? actual == null : actual != null && actual.getDrawParameters().vertexCount() == 24
                        && actual.getBuffer().mismatch(expected.getBuffer()) == -1, "independent fill alpha and face order");
            }
            BufferBuilder oldEdges = new BufferBuilder(allocator, VertexFormat.DrawMode.LINES,
                    VertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH);
            for (int i = 0; i < EDGES.length; i += 2) {
                float[] p = corners[EDGES[i]], q = corners[EDGES[i + 1]];
                float dx = q[0] - p[0], dy = q[1] - p[1], dz = q[2] - p[2];
                float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (length > 1.0E-4F) { dx /= length; dy /= length; dz /= length; }
                else { dx = dz = 0; dy = 1; }
                for (float[] point : new float[][]{p, q}) {
                    oldEdges.vertex(matrix, point[0], point[1], point[2]).color(r, g, b, (color >>> 24) / 255F)
                            .normal(dx, dy, dz).lineWidth(Math.max(width, 1));
                }
            }
            try (BuiltBuffer expected = oldEdges.end(); BuiltBuffer actual = edges.end()) {
                check(actual.getDrawParameters().vertexCount() == 48, "twelve expanded line segments");
                check(expected.getBuffer().mismatch(actual.getBuffer()) == -1,
                        "outline position, RGBA, normal and line width");
            }
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
}
