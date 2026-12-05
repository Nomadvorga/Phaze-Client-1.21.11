package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.model.ModelPart;
import net.minecraft.util.math.Direction;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** Independently constructed shell: texture-mapped outer planes and exposed texel walls. */
final class SkinLayerGeometry {
    private static final EnumSet<Direction> ALL = EnumSet.allOf(Direction.class);

    private SkinLayerGeometry() {}

    static ThreeDSkinsMesh build(byte[] alpha, int w, int h, int d,
                                 float x, float y, float z, int u, int v) {
        List<ThreeDSkinsVoxelizer.VoxelQuad> quads = new ArrayList<>();
        ModelPart.Cuboid shell = new ModelPart.Cuboid(u, v, x, y, z, w, h, d, 0, 0, 0, false, 64, 64, ALL);
        List<Cell> cells = new ArrayList<>();
        Cell[][] volume = new Cell[w * h * d][];
        for (ModelPart.Quad surface : shell.sides) {
            ModelPart.Vertex[] corners = surface.vertices();
            int minU = 64, minV = 64, maxU = 0, maxV = 0;
            for (ModelPart.Vertex corner : corners) {
                minU = Math.min(minU, Math.round(corner.u() * 64));
                maxU = Math.max(maxU, Math.round(corner.u() * 64));
                minV = Math.min(minV, Math.round(corner.v() * 64));
                maxV = Math.max(maxV, Math.round(corner.v() * 64));
            }
            Vector3f normal = new Vector3f(surface.direction());
            for (int texV = minV; texV < maxV; texV++) for (int texU = minU; texU < maxU; texU++) {
                int opacity = pixel(alpha, texU, texV);
                if (opacity > 0 && opacity < 255) opacity = 1;
                if (opacity == 0) continue;
                float[] lower = point(corners, (texU - minU) / (float) (maxU - minU),
                        (texV - minV) / (float) (maxV - minV), minU, minV, maxU, maxV);
                float[] upper = point(corners, (texU + 1 - minU) / (float) (maxU - minU),
                        (texV + 1 - minV) / (float) (maxV - minV), minU, minV, maxU, maxV);
                float px = Math.min(lower[0], upper[0]) - Math.max(0, normal.x);
                float py = Math.min(lower[1], upper[1]) - Math.max(0, normal.y);
                float pz = Math.min(lower[2], upper[2]) - Math.max(0, normal.z);
                int cx = Math.round(px - x), cy = Math.round(py - y), cz = Math.round(pz - z);
                int index = (cy * d + cz) * w + cx;
                if (volume[index] == null) volume[index] = new Cell[6];
                Cell cell = new Cell(px, py, pz, texU, texV, opacity, normal);
                volume[index][axis(normal)] = cell;
                cells.add(cell);
            }
        }
        cells.sort(java.util.Comparator.comparingInt((Cell cell) -> emissionOrder(cell.normal))
                .thenComparingInt(Cell::u).thenComparingInt(Cell::v));
        for (Cell cell : cells) {
                float px = cell.x, py = cell.y, pz = cell.z;
                Vector3f normal = cell.normal;
                int texU = cell.u, texV = cell.v;
                int cx = Math.round(px - x), cy = Math.round(py - y), cz = Math.round(pz - z);
                ModelPart.Cuboid voxel = new ModelPart.Cuboid(0, 0, px, py, pz, 1, 1, 1, 0, 0, 0, false, 64, 64, ALL);
                java.util.Arrays.sort(voxel.sides, java.util.Comparator.comparingInt(side -> emissionOrder(side.direction())));
                for (ModelPart.Quad side : voxel.sides) {
                    if (side.direction().dot(normal) > .5f) continue;
                    int nx = cx + (int) side.direction().x(), ny = cy + (int) side.direction().y(), nz = cz + (int) side.direction().z();
                    if (nx >= 0 && nx < w && ny >= 0 && ny < h && nz >= 0 && nz < d) {
                        int adjacent = nx > 0 && nx < w - 1 && ny > 0 && ny < h - 1 && nz > 0 && nz < d - 1 ? 255 : 0;
                        Cell[] neighbors = volume[(ny * d + nz) * w + nx];
                        if (neighbors != null) {
                            Cell parallel = neighbors[axis(normal)], facing = neighbors[axis(side.direction())];
                            if (side.direction().dot(normal) < -.5f) {
                                for (Cell neighbor : neighbors) if (neighbor != null) adjacent = Math.max(adjacent, neighbor.alpha);
                            } else if (parallel != null) adjacent = Math.max(adjacent, parallel.alpha);
                            else if (facing != null) adjacent = Math.max(adjacent, facing.alpha);
                        }
                        if (side.direction().dot(normal) < -.5f ? adjacent > 0 : adjacent >= cell.alpha) continue;
                    }
                    List<Vector3f> polygon = new ArrayList<>();
                    for (ModelPart.Vertex vertex : side.vertices()) polygon.add(new Vector3f(vertex.x(), vertex.y(), vertex.z()));
                    for (Cell other : volume[(cy * d + cz) * w + cx]) {
                        if (other == null || other == cell) continue;
                        Vector3f plane = new Vector3f(normal).sub(other.normal);
                        polygon = clip(polygon, plane, px + .5f, py + .5f, pz + .5f);
                    }
                    if (polygon.size() < 3) continue;
                    var vertices = new ThreeDSkinsVoxelizer.VoxelVertex[4];
                    for (int i = 0; i < 4; i++) {
                        Vector3f p = polygon.get(Math.min(i, polygon.size() - 1));
                        vertices[i] = new ThreeDSkinsVoxelizer.VoxelVertex(p.x(), p.y(), p.z(),
                                (texU + (i == 0 || i == 3 ? 1 : 0)) / 64f,
                                (texV + (i >= 2 ? 1 : 0)) / 64f);
                    }
                    quads.add(new ThreeDSkinsVoxelizer.VoxelQuad(vertices, new Vector3f(side.direction())));
                }
        }
        for (ModelPart.Quad surface : shell.sides) {
            var vertices = new ThreeDSkinsVoxelizer.VoxelVertex[4];
            for (int i = 0; i < 4; i++) {
                ModelPart.Vertex p = surface.vertices()[i];
                vertices[i] = new ThreeDSkinsVoxelizer.VoxelVertex(p.x(), p.y(), p.z(), p.u(), p.v());
            }
            quads.add(new ThreeDSkinsVoxelizer.VoxelQuad(vertices, new Vector3f(surface.direction())));
        }
        return new ThreeDSkinsMesh(quads, quads.size() - 6);
    }

    private record Cell(float x, float y, float z, int u, int v, int alpha, Vector3f normal) {}

    private static int axis(org.joml.Vector3fc normal) {
        return normal.x() < 0 ? 0 : normal.x() > 0 ? 1 : normal.y() < 0 ? 2 : normal.y() > 0 ? 3 : normal.z() < 0 ? 4 : 5;
    }

    private static int emissionOrder(org.joml.Vector3fc normal) {
        return normal.y() < 0 ? 0 : normal.y() > 0 ? 1 : normal.z() < 0 ? 2 : normal.z() > 0 ? 3 : normal.x() < 0 ? 4 : 5;
    }

    private static List<Vector3f> clip(List<Vector3f> polygon, Vector3f normal, float x, float y, float z) {
        List<Vector3f> result = new ArrayList<>();
        for (int i = 0; i < polygon.size(); i++) {
            Vector3f a = polygon.get(i), b = polygon.get((i + 1) % polygon.size());
            float da = normal.x * (a.x - x) + normal.y * (a.y - y) + normal.z * (a.z - z);
            float db = normal.x * (b.x - x) + normal.y * (b.y - y) + normal.z * (b.z - z);
            if (Math.abs(da) < .00001f) da = 0;
            if (Math.abs(db) < .00001f) db = 0;
            if (da >= 0 && (result.isEmpty() || !result.getLast().equals(a))) result.add(a);
            if (da < 0 && db > 0 || da > 0 && db < 0) result.add(new Vector3f(a).lerp(b, da / (da - db)));
        }
        if (result.size() > 1 && result.getFirst().equals(result.getLast())) result.removeLast();
        return result;
    }

    private static float[] point(ModelPart.Vertex[] corners, float u, float v, int minU, int minV, int maxU, int maxV) {
        // The vanilla quad's UVs identify its affine basis, including top/bottom flips.
        ModelPart.Vertex origin = null, axisU = null, axisV = null;
        for (ModelPart.Vertex c : corners) {
            int cu = Math.round(c.u() * 64), cv = Math.round(c.v() * 64);
            if (cu == minU && cv == minV) origin = c;
            else if (cu == maxU && cv == minV) axisU = c;
            else if (cu == minU && cv == maxV) axisV = c;
        }
        return new float[]{origin.x() + (axisU.x() - origin.x()) * u + (axisV.x() - origin.x()) * v,
                origin.y() + (axisU.y() - origin.y()) * u + (axisV.y() - origin.y()) * v,
                origin.z() + (axisU.z() - origin.z()) * u + (axisV.z() - origin.z()) * v};
    }

    private static int pixel(byte[] alpha, int u, int v) {
        return u >= 0 && u < 64 && v >= 0 && v < 64 ? alpha[v * 64 + u] & 255 : 0;
    }
}
