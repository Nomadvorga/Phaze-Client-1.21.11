package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/** Previous packed production loop, frozen before the second optimization. */
final class ThreeDSkinsPackedBaseline {
    private static final float[][] NORMALS = {{0,0,-1}, {0,0,1}, {-1,0,0}, {1,0,0}, {0,-1,0}, {0,1,0}};
    private final float[] vertices;
    private final byte[] directions;

    ThreeDSkinsPackedBaseline(List<ThreeDSkinsVoxelizer.VoxelQuad> quads) {
        vertices = new float[quads.size() * 20];
        directions = new byte[quads.size()];
        int offset = 0;
        for (int q = 0; q < quads.size(); q++) {
            Vector3f n = quads.get(q).normal();
            directions[q] = (byte) (n.z < 0 ? 0 : n.z > 0 ? 1 : n.x < 0 ? 2 : n.x > 0 ? 3 : n.y < 0 ? 4 : 5);
            if (quads instanceof ThreeDSkinsMesh mesh && mesh.rawNormal(q)) directions[q] += 6;
            for (var v : quads.get(q).vertices()) {
                vertices[offset++] = v.x(); vertices[offset++] = v.y(); vertices[offset++] = v.z();
                vertices[offset++] = v.u(); vertices[offset++] = v.v();
            }
        }
    }

    void render(MatrixStack.Entry entry, VertexConsumer consumer, int light, int overlay, int color) {
        Vector3f scratch = new Vector3f();
        float[] normals = new float[36];
        for (int i = 0; i < NORMALS.length; i++) {
            entry.transformNormal(NORMALS[i][0], NORMALS[i][1], NORMALS[i][2], scratch);
            normals[i * 3] = scratch.x; normals[i * 3 + 1] = scratch.y; normals[i * 3 + 2] = scratch.z;
            entry.getNormalMatrix().transform(NORMALS[i][0], NORMALS[i][1], NORMALS[i][2], scratch);
            normals[18 + i * 3] = scratch.x; normals[19 + i * 3] = scratch.y; normals[20 + i * 3] = scratch.z;
        }
        Matrix4f matrix = entry.getPositionMatrix();
        for (int q = 0; q < directions.length; q++) {
            int n = directions[q] * 3;
            for (int v = q * 20; v < (q + 1) * 20; v += 5) {
                matrix.transformPosition(vertices[v], vertices[v + 1], vertices[v + 2], scratch);
                consumer.vertex(scratch.x, scratch.y, scratch.z, color, vertices[v + 3], vertices[v + 4],
                        overlay, light, normals[n], normals[n + 1], normals[n + 2]);
            }
        }
    }
}
