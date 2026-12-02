package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/** Render-thread view of a live path: no per-frame copy of its unchanged tail. */
final class PredictionTrailSlice extends AbstractList<Vec3d> implements RandomAccess {
    private static final int GROUP_SIZE = 16;
    private Predictions.TrajectoryResult indexed;
    private List<Vec3d> path = List.of();
    private double[] bounds = new double[0];
    private int groups, first, size, testedSegments, rejectedGroups;
    private Vec3d head;
    private double minX, minY, minZ, maxX, maxY, maxZ;

    PredictionTrailSlice prepare(Predictions.TrajectoryResult result, Vec3d current) {
        if (indexed != result) index(result);
        testedSegments = rejectedGroups = 0;
        head = current;
        if (current == null || path.size() < 2) {
            first = 0;
            size = path.size();
            return this;
        }
        int best = 0;
        double bestDistance = Double.MAX_VALUE;
        // Groups are visited in original order. A distance tie always retains the earlier segment.
        for (int group = 0; group < groups; group++) {
            int offset = group * 6;
            double dx = distance(current.x, bounds[offset], bounds[offset + 3]);
            double dy = distance(current.y, bounds[offset + 1], bounds[offset + 4]);
            double dz = distance(current.z, bounds[offset + 2], bounds[offset + 5]);
            if (dx * dx + dy * dy + dz * dz >= bestDistance) {
                rejectedGroups++;
                continue;
            }
            int end = Math.min(path.size() - 1, (group + 1) * GROUP_SIZE);
            for (int i = group * GROUP_SIZE; i < end; i++) {
                testedSegments++;
                Vec3d a = path.get(i), b = path.get(i + 1);
                double abX = b.x - a.x, abY = b.y - a.y, abZ = b.z - a.z;
                double length2 = abX * abX + abY * abY + abZ * abZ;
                if (length2 < 1E-9) continue;
                double t = ((current.x - a.x) * abX + (current.y - a.y) * abY + (current.z - a.z) * abZ) / length2;
                if (t < 0) t = 0;
                else if (t > 1) t = 1;
                double px = a.x + abX * t, py = a.y + abY * t, pz = a.z + abZ * t;
                dx = px - current.x;
                dy = py - current.y;
                dz = pz - current.z;
                double d = dx * dx + dy * dy + dz * dz;
                if (d < bestDistance) {
                    bestDistance = d;
                    best = i;
                }
            }
        }
        first = best + 1;
        size = 1 + path.size() - first;
        return this;
    }

    private void index(Predictions.TrajectoryResult result) {
        indexed = result;
        path = result == null || result.path() == null ? List.of() : result.path();
        groups = Math.max(0, (path.size() - 1 + GROUP_SIZE - 1) / GROUP_SIZE);
        if (bounds.length < groups * 6) bounds = new double[groups * 6];
        minX = minY = minZ = Double.POSITIVE_INFINITY;
        maxX = maxY = maxZ = Double.NEGATIVE_INFINITY;
        for (int group = 0; group < groups; group++) {
            double lx = Double.POSITIVE_INFINITY, ly = lx, lz = lx;
            double hx = Double.NEGATIVE_INFINITY, hy = hx, hz = hx;
            int start = group * GROUP_SIZE, end = Math.min(path.size() - 1, start + GROUP_SIZE);
            for (int i = start; i <= end; i++) {
                Vec3d p = path.get(i);
                lx = Math.min(lx, p.x); ly = Math.min(ly, p.y); lz = Math.min(lz, p.z);
                hx = Math.max(hx, p.x); hy = Math.max(hy, p.y); hz = Math.max(hz, p.z);
                if (i < end) {
                    // Enclose even a+(b-a)*1's rounded endpoint, used by the exact closest-segment math.
                    Vec3d b = path.get(i + 1);
                    double x = p.x + (b.x - p.x), y = p.y + (b.y - p.y), z = p.z + (b.z - p.z);
                    lx = Math.min(lx, x); ly = Math.min(ly, y); lz = Math.min(lz, z);
                    hx = Math.max(hx, x); hy = Math.max(hy, y); hz = Math.max(hz, z);
                }
            }
            int offset = group * 6;
            bounds[offset] = lx; bounds[offset + 1] = ly; bounds[offset + 2] = lz;
            bounds[offset + 3] = hx; bounds[offset + 4] = hy; bounds[offset + 5] = hz;
            minX = Math.min(minX, lx); minY = Math.min(minY, ly); minZ = Math.min(minZ, lz);
            maxX = Math.max(maxX, hx); maxY = Math.max(maxY, hy); maxZ = Math.max(maxZ, hz);
        }
        if (result != null && result.type() != HitResult.Type.MISS && result.impact() != null) {
            Vec3d p = result.impact();
            minX = Math.min(minX, p.x); minY = Math.min(minY, p.y); minZ = Math.min(minZ, p.z);
            maxX = Math.max(maxX, p.x); maxY = Math.max(maxY, p.y); maxZ = Math.max(maxZ, p.z);
        }
    }

    /** -1 outside, 0 crossing/uncertain, 1 wholly inside the padded line frustum. */
    int classify(PredictionLineCuller culler, Vec3d camera) {
        if (head == null || size < 2) return 0;
        return culler.classify(Math.min(minX, head.x) - camera.x, Math.min(minY, head.y) - camera.y,
                Math.min(minZ, head.z) - camera.z, Math.max(maxX, head.x) - camera.x,
                Math.max(maxY, head.y) - camera.y, Math.max(maxZ, head.z) - camera.z);
    }

    private static double distance(double value, double min, double max) {
        return value < min ? min - value : value > max ? value - max : 0;
    }

    @Override public Vec3d get(int index) {
        Objects.checkIndex(index, size);
        if (index == 0 && head != null && path.size() >= 2) return head;
        if (index == size - 1 && indexed != null && indexed.type() != HitResult.Type.MISS) return indexed.impact();
        return path.get(head == null || path.size() < 2 ? index : first + index - 1);
    }

    @Override public int size() { return size; }
    int testedSegments() { return testedSegments; }
    int rejectedGroups() { return rejectedGroups; }
}
