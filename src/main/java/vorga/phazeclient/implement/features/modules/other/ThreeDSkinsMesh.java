package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;

/** Immutable texel geometry. Rendering never reconstructs the diagnostic quad objects. */
public final class ThreeDSkinsMesh extends AbstractList<ThreeDSkinsVoxelizer.VoxelQuad> implements RandomAccess {
    private static final float[][] NORMALS = {
            {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}
    };
    private final float[] positions;
    private final int[] indices;
    private final float[] textureCoordinates;
    private final byte[] directions;
    private final int normalModes;
    private static final ThreadLocal<ArrayDeque<Scratch>> SCRATCH = ThreadLocal.withInitial(ArrayDeque::new);

    private record Position(float x, float y, float z) {}

    ThreeDSkinsMesh(List<ThreeDSkinsVoxelizer.VoxelQuad> quads) {
        this(quads, 0);
    }

    ThreeDSkinsMesh(List<ThreeDSkinsVoxelizer.VoxelQuad> quads, int voxelWalls) {
        indices = new int[quads.size() * 4];
        textureCoordinates = new float[quads.size() * 8];
        directions = new byte[quads.size()];
        Map<Position, Integer> unique = new HashMap<>();
        float[] points = new float[quads.size() * 12];
        int vertexIndex = 0;
        int modes = 0;
        for (int q = 0; q < quads.size(); q++) {
            var quad = quads.get(q);
            Vector3f normal = quad.normal();
            int direction = normal.z() < 0 ? 0 : normal.z() > 0 ? 1
                    : normal.x() < 0 ? 2 : normal.x() > 0 ? 3 : normal.y() < 0 ? 4 : 5;
            directions[q] = (byte) (direction + (q < voxelWalls ? 6 : 0));
            modes |= 1 << directions[q];
            for (var vertex : quad.vertices()) {
                Position position = new Position(vertex.x(), vertex.y(), vertex.z());
                Integer index = unique.get(position);
                if (index == null) {
                    index = unique.size() * 3;
                    unique.put(position, index);
                    points[index] = vertex.x(); points[index + 1] = vertex.y(); points[index + 2] = vertex.z();
                }
                indices[vertexIndex] = index;
                textureCoordinates[vertexIndex * 2] = vertex.u();
                textureCoordinates[vertexIndex * 2 + 1] = vertex.v();
                vertexIndex++;
            }
        }
        positions = Arrays.copyOf(points, unique.size() * 3);
        normalModes = modes;
    }

    @Override public int size() { return directions.length; }

    private ThreeDSkinsMesh(ThreeDSkinsMesh mesh, float x, float y, float z) {
        positions = mesh.positions.clone();
        for (int i = 0; i < positions.length; i += 3) {
            positions[i] += x; positions[i + 1] += y; positions[i + 2] += z;
        }
        indices = mesh.indices;
        textureCoordinates = mesh.textureCoordinates;
        directions = mesh.directions;
        normalModes = mesh.normalModes;
    }

    ThreeDSkinsMesh translated(float x, float y, float z) { return new ThreeDSkinsMesh(this, x, y, z); }

    int packedBytes() { return (positions.length + textureCoordinates.length + indices.length) * Integer.BYTES + directions.length; }

    /** A read-only compatibility/debug view; the hot path uses the primitive arrays directly. */
    @Override public ThreeDSkinsVoxelizer.VoxelQuad get(int index) {
        java.util.Objects.checkIndex(index, size());
        var result = new ThreeDSkinsVoxelizer.VoxelVertex[4];
        for (int i = 0; i < 4; i++) {
            int v = index * 4 + i, p = indices[v], uv = v * 2;
            result[i] = new ThreeDSkinsVoxelizer.VoxelVertex(positions[p], positions[p + 1],
                    positions[p + 2], textureCoordinates[uv], textureCoordinates[uv + 1]);
        }
        float[] normal = NORMALS[directions[index] % 6];
        return new ThreeDSkinsVoxelizer.VoxelQuad(result, new Vector3f(normal[0], normal[1], normal[2]));
    }

    boolean rawNormal(int quad) { return directions[quad] >= 6; }

    /**
     * Same JOML position and vanilla normal operations as VertexConsumer's matrix overloads.
     * Each distinct point is transformed once. UVs, order, normals and the complete
     * native vertex stream stay unchanged. Scratch is leased for this synchronous
     * replay only, so nested consumers cannot corrupt an outer render's points.
     */
    void render(MatrixStack.Entry entry, VertexConsumer consumer, int light, int overlay, int color) {
        if (indices.length == 0) return;
        ArrayDeque<Scratch> pool = SCRATCH.get();
        Scratch workspace = pool.pollFirst();
        if (workspace == null) workspace = new Scratch();
        try {
        Vector3f scratch = workspace.vector;
        float[] normals = workspace.normals;
        for (int i = 0; i < NORMALS.length; i++) {
            float[] axis = NORMALS[i];
            if ((normalModes & 1 << i) != 0) {
                entry.transformNormal(axis[0], axis[1], axis[2], scratch);
                normals[i * 3] = scratch.x();
                normals[i * 3 + 1] = scratch.y();
                normals[i * 3 + 2] = scratch.z();
            }
            if ((normalModes & 1 << (i + 6)) != 0) {
                entry.getNormalMatrix().transform(axis[0], axis[1], axis[2], scratch);
                normals[18 + i * 3] = scratch.x;
                normals[19 + i * 3] = scratch.y;
                normals[20 + i * 3] = scratch.z;
            }
        }
        Matrix4f matrix = entry.getPositionMatrix();
        float[] transformed = workspace.positions(positions.length);
        for (int p = 0; p < positions.length; p += 3) {
            matrix.transformPosition(positions[p], positions[p + 1], positions[p + 2], scratch);
            transformed[p] = scratch.x; transformed[p + 1] = scratch.y; transformed[p + 2] = scratch.z;
        }
        for (int q = 0; q < directions.length; q++) {
            int n = directions[q] * 3;
            float nx = normals[n], ny = normals[n + 1], nz = normals[n + 2];
            for (int v = q * 4; v < (q + 1) * 4; v++) {
                int p = indices[v], uv = v * 2;
                consumer.vertex(transformed[p], transformed[p + 1], transformed[p + 2], color,
                        textureCoordinates[uv], textureCoordinates[uv + 1],
                        overlay, light, nx, ny, nz);
            }
        }
        } finally {
            if (pool.size() < 2) pool.addFirst(workspace);
        }
    }

    private static final class Scratch {
        private final Vector3f vector = new Vector3f();
        private final float[] normals = new float[36];
        private float[] points = new float[0];
        private float[] positions(int length) {
            if (points.length < length) points = new float[length];
            return points;
        }
    }
}
