package vorga.phazeclient.implement.features.modules.other;

import org.joml.Matrix4f;

/** Conservative reject-only culling of the vanilla expanded line quads, before native mesh writes. */
final class PredictionLineCuller {
    // core/rendertype_lines.vsh shrinks VIEW xyz before projection. The caller supplies that clip matrix.
    static final float VIEW_SHRINK = 1 - 1F / 256;
    private final double[] planes = new double[24];
    private boolean valid;
    private float wx, wy, wz, ww;

    void set(Matrix4f clip, float width, int screenWidth, int screenHeight) {
        valid = screenWidth > 0 && screenHeight > 0 && Float.isFinite(width);
        wx = clip.m03(); wy = clip.m13(); wz = clip.m23(); ww = clip.m33();
        // Shader's maximal NDC offset is LineWidth / ScreenSize, plus two physical pixels of guard.
        double x = 1 + (Math.max(1, width) + 4) / screenWidth;
        double y = 1 + (Math.max(1, width) + 4) / screenHeight;
        plane(0, x * clip.m03() + clip.m00(), x * clip.m13() + clip.m10(), x * clip.m23() + clip.m20(), x * clip.m33() + clip.m30());
        plane(1, x * clip.m03() - clip.m00(), x * clip.m13() - clip.m10(), x * clip.m23() - clip.m20(), x * clip.m33() - clip.m30());
        plane(2, y * clip.m03() + clip.m01(), y * clip.m13() + clip.m11(), y * clip.m23() + clip.m21(), y * clip.m33() + clip.m31());
        plane(3, y * clip.m03() - clip.m01(), y * clip.m13() - clip.m11(), y * clip.m23() - clip.m21(), y * clip.m33() - clip.m31());
        plane(4, clip.m03() + clip.m02(), clip.m13() + clip.m12(), clip.m23() + clip.m22(), clip.m33() + clip.m32());
        plane(5, clip.m03() - clip.m02(), clip.m13() - clip.m12(), clip.m23() - clip.m22(), clip.m33() - clip.m32());
    }

    private void plane(int plane, double x, double y, double z, double w) {
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 0) || !Double.isFinite(length) || !Double.isFinite(w)) valid = false;
        int offset = plane * 4;
        planes[offset] = x / length; planes[offset + 1] = y / length;
        planes[offset + 2] = z / length; planes[offset + 3] = w / length;
    }

    int outcode(double x, double y, double z) {
        if (!valid || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return 0;
        // Covers CPU float vertex conversion, combined matrix rounding and the shader's separate multiplies.
        double error = (Math.abs(x) + Math.abs(y) + Math.abs(z) + 1) * 0.0001;
        // A segment crossing the eye plane is left entirely to the GPU's homogeneous clipper.
        if (wx * x + wy * y + wz * z + ww <= error) return 0;
        int code = 0;
        for (int plane = 0, offset = 0; plane < 6; plane++, offset += 4)
            if (planes[offset] * x + planes[offset + 1] * y + planes[offset + 2] * z + planes[offset + 3] < -error)
                code |= 1 << plane;
        return code;
    }

    boolean reject(double sx, double sy, double sz, double ex, double ey, double ez) {
        int start = outcode(sx, sy, sz);
        return start != 0 && (start & outcode(ex, ey, ez)) != 0;
    }

    int classify(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (!valid || !Double.isFinite(minX + minY + minZ + maxX + maxY + maxZ)) return 0;
        double error = (Math.max(Math.abs(minX), Math.abs(maxX)) + Math.max(Math.abs(minY), Math.abs(maxY))
                + Math.max(Math.abs(minZ), Math.abs(maxZ)) + 1) * 0.0001;
        double nearW = wx * (wx >= 0 ? minX : maxX) + wy * (wy >= 0 ? minY : maxY)
                + wz * (wz >= 0 ? minZ : maxZ) + ww;
        if (nearW <= error) return 0;
        boolean inside = true;
        for (int offset = 0; offset < 24; offset += 4) {
            double x = planes[offset], y = planes[offset + 1], z = planes[offset + 2], w = planes[offset + 3];
            double high = x * (x >= 0 ? maxX : minX) + y * (y >= 0 ? maxY : minY) + z * (z >= 0 ? maxZ : minZ) + w;
            if (high < -error) return -1;
            double low = x * (x >= 0 ? minX : maxX) + y * (y >= 0 ? minY : maxY) + z * (z >= 0 ? minZ : maxZ) + w;
            if (low < error) inside = false;
        }
        return inside ? 1 : 0;
    }
}
