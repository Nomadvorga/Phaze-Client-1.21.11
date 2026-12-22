package vorga.phazeclient.implement.cosmetics;

import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.ColorHelper;
import org.lwjgl.system.MemoryUtil;

public final class CosmeticsVertexData {
    private CosmeticsVertexData() { }

    public static void write(long target, float[] data, MatrixStack.Entry transform, int light, int color) {
        var position = transform.getPositionMatrix();
        float m00 = position.m00(), m01 = position.m01(), m02 = position.m02();
        float m10 = position.m10(), m11 = position.m11(), m12 = position.m12();
        float m20 = position.m20(), m21 = position.m21(), m22 = position.m22();
        float m30 = position.m30(), m31 = position.m31(), m32 = position.m32();
        var normal = transform.getNormalMatrix();
        float n00 = normal.m00, n01 = normal.m01, n02 = normal.m02;
        float n10 = normal.m10, n11 = normal.m11, n12 = normal.m12;
        float n20 = normal.m20, n21 = normal.m21, n22 = normal.m22;
        int rgba = ColorHelper.toAbgr(color);
        for (int offset = 0; offset < data.length; offset += 23) {
            float dx = data[offset + 20], dy = data[offset + 21], dz = data[offset + 22];
            float nx = n00 * dx + n10 * dy + n20 * dz;
            float ny = n01 * dx + n11 * dy + n21 * dz;
            float nz = n02 * dx + n12 * dy + n22 * dz;
            float lengthSq = nx * nx + ny * ny + nz * nz;
            if (Math.abs(lengthSq - 1.0F) > 1.0E-3F && lengthSq > 1.0E-10F) {
                float inverse = (float) (1.0 / Math.sqrt(lengthSq));
                nx *= inverse; ny *= inverse; nz *= inverse;
            }
            int packedNormal = packNormal(nx) | packNormal(ny) << 8 | packNormal(nz) << 16;
            for (int vertex = 0; vertex < 20; vertex += 5) {
                int index = offset + vertex;
                float x = data[index], y = data[index + 1], z = data[index + 2];
                MemoryUtil.memPutFloat(target, m00 * x + m10 * y + m20 * z + m30);
                MemoryUtil.memPutFloat(target + 4, m01 * x + m11 * y + m21 * z + m31);
                MemoryUtil.memPutFloat(target + 8, m02 * x + m12 * y + m22 * z + m32);
                MemoryUtil.memPutInt(target + 12, rgba);
                MemoryUtil.memPutFloat(target + 16, data[index + 3]);
                MemoryUtil.memPutFloat(target + 20, data[index + 4]);
                MemoryUtil.memPutInt(target + 24, OverlayTexture.DEFAULT_UV);
                MemoryUtil.memPutInt(target + 28, light);
                MemoryUtil.memPutInt(target + 32, packedNormal);
                target += 36;
            }
        }
    }

    private static int packNormal(float value) {
        return (int) (Math.max(-1.0F, Math.min(1.0F, value)) * 127.0F) & 255;
    }
}
