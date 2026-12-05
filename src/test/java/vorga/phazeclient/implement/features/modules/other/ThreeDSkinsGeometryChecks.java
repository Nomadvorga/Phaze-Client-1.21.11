package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BuiltBuffer;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Quaternionf;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.render.QueuedVertexConsumers;

/** Frozen pre-optimization geometry fingerprints and exact native vertex-stream comparisons. */
public final class ThreeDSkinsGeometryChecks {
    static final int[][] PARTS = {
            {8, 8, 8, -4, -8, -4, 32, 0}, {8, 12, 4, -4, 0, -2, 16, 32},
            {4, 12, 4, -3, -2, -2, 40, 32}, {3, 12, 4, -2, -2, -2, 40, 32},
            {4, 12, 4, -1, -2, -2, 48, 48}, {3, 12, 4, -1, -2, -2, 48, 48},
            {4, 12, 4, -2, 0, -2, 0, 32}, {4, 12, 4, -2, 0, -2, 0, 48}
    };
    // SHA-256 over raw float bits, vertex/face order and normals, across all eight parts
    // and depths .2/.65/1.2. Captured from the original compiled 1.21.11 voxelizer.
    private static final String[] GOLDEN = {
            "2ea9ab9198d1638007400cd2c3bef1cc745b864b76011a0e1bc52180ac6452d4",
            "b1a86c2053f932c873d13d340eaeb204697f9695a7e1ebe5640061ecc079b1fc",
            "19bc259ee263c039474d9631c6eed538ac66b83229d8c244f56549c1bf25d43b",
            "1c278e0f4b8bc256333d66e60b36d95a25a68b250bdd54b4cc7b238517281e3d"
    };

    public static void main(String[] args) throws Exception {
        for (int pattern = 0; pattern < GOLDEN.length; pattern++) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (float thickness : new float[]{.2f, .65f, 1.2f}) {
                for (int[] part : PARTS) {
                    List<ThreeDSkinsVoxelizer.VoxelQuad> quads = geometry(pattern, thickness, part);
                    hash(digest, quads.size());
                    for (var quad : quads) {
                        hash(digest, Float.floatToRawIntBits(quad.normal().x()));
                        hash(digest, Float.floatToRawIntBits(quad.normal().y()));
                        hash(digest, Float.floatToRawIntBits(quad.normal().z()));
                        for (var vertex : quad.vertices()) {
                            hash(digest, Float.floatToRawIntBits(vertex.x()));
                            hash(digest, Float.floatToRawIntBits(vertex.y()));
                            hash(digest, Float.floatToRawIntBits(vertex.z()));
                            hash(digest, Float.floatToRawIntBits(vertex.u()));
                            hash(digest, Float.floatToRawIntBits(vertex.v()));
                        }
                    }
                    checkStream(quads);
                }
            }
            String result = HexFormat.of().formatHex(digest.digest());
            require(result.equals(GOLDEN[pattern]), "Original geometry changed for pattern " + pattern + ": " + result);
        }
        for (int pattern = 0; pattern < 4; pattern++) for (int[] part : PARTS) checkStream(currentGeometry(pattern, part));
        System.out.println("3D Skins: frozen legacy fingerprints and exact native streams for legacy/current geometry passed");
    }

    /** Fixtures include every seam, isolated texels, holes and non-symmetric slim UVs. */
    static boolean occupied(int pattern, int u, int v) {
        return switch (pattern) {
            case 0 -> false;
            case 1 -> true;
            case 2 -> (u + v) % 2 == 0;
            case 3 -> ((u * 73428767 ^ v * 912931) & 7) < 3;
            default -> throw new IllegalArgumentException();
        };
    }

    @SuppressWarnings("unchecked")
    static List<ThreeDSkinsVoxelizer.VoxelQuad> geometry(int pattern, float thickness, int[] part) throws Exception {
        Class<?> sourceClass = Class.forName(ThreeDSkinsLegacyVoxelizer.class.getName() + "$SkinSource");
        Constructor<?> constructor = sourceClass.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        // The boolean[] branch allows capturing the fingerprints from the unmodified binary.
        Object mask;
        if (constructor.getParameterTypes()[0] == boolean[].class) {
            boolean[] bits = new boolean[4096];
            for (int v = 0; v < 64; v++) for (int u = 0; u < 64; u++) bits[v * 64 + u] = occupied(pattern, u, v);
            mask = bits;
        } else {
            long[] bits = new long[64];
            for (int v = 0; v < 64; v++) for (int u = 0; u < 64; u++) if (occupied(pattern, u, v)) bits[v] |= 1L << u;
            mask = bits;
        }
        Object source = constructor.newInstance(mask);
        Method build = ThreeDSkinsLegacyVoxelizer.class.getDeclaredMethod("buildLayer", sourceClass, List.class,
                int.class, int.class, int.class, float.class, float.class, float.class, float.class,
                int.class, int.class, float.class);
        build.setAccessible(true);
        List<ThreeDSkinsVoxelizer.VoxelQuad> result = new ArrayList<>();
        build.invoke(null, source, result, part[0], part[1], part[2], (float) part[3], (float) part[4],
                (float) part[5], 0f, part[6], part[7], thickness);
        return result;
    }

    static ThreeDSkinsMesh currentGeometry(int pattern, int[] part) {
        byte[] alpha = new byte[4096];
        for (int v = 0; v < 64; v++) for (int u = 0; u < 64; u++) alpha[v * 64 + u] = (byte) (occupied(pattern, u, v) ? 255 : 0);
        return SkinLayerGeometry.build(alpha, part[0], part[1], part[2], part[3], part[4], part[5], part[6], part[7]);
    }

    private static void checkStream(List<ThreeDSkinsVoxelizer.VoxelQuad> quads) {
        require(VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL.getVertexSize() == 36,
                "Native entity format must match the explicit padding exclusion");
        ThreeDSkinsMesh mesh = quads instanceof ThreeDSkinsMesh current ? current : new ThreeDSkinsMesh(quads);
        require(mesh.size() == quads.size(), "Packed mesh preserves face count");
        for (int i = 0; i < mesh.size(); i++) {
            require(mesh.get(i).normal().equals(quads.get(i).normal())
                    && java.util.Arrays.equals(mesh.get(i).vertices(), quads.get(i).vertices()),
                    "Packed mesh preserves every diagnostic vertex, UV and normal");
        }
        for (int pose = 0; pose < 4; pose++) {
            MatrixStack matrices = new MatrixStack();
            matrices.translate(1.275, -3.125, 8.825);
            matrices.multiply(new Quaternionf().rotationXYZ(.21f + pose * .31f, -.8f, .17f));
            if (pose == 1) matrices.scale(.07f, .12f, .09f);
            else if (pose == 2) matrices.scale(-.0625f, .0625f, -.0625f);
            else matrices.scale(.0625f, .0625f, .0625f);
            int color = new int[]{0xFFFFFFFF, 0x26FFFFFF, 0xFF26A3E8, 0xFF017FFE}[pose];
            try (BufferAllocator a = new BufferAllocator(262144); BufferAllocator b = new BufferAllocator(262144)) {
                BufferBuilder before = new BufferBuilder(a, VertexFormat.DrawMode.QUADS,
                        VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL);
                BufferBuilder after = new BufferBuilder(b, VertexFormat.DrawMode.QUADS,
                        VertexFormats.POSITION_COLOR_TEXTURE_OVERLAY_LIGHT_NORMAL);
                QueuedVertexConsumers staging = QueuedVertexConsumers.borrow();
                var layer = RenderLayers.entityCutoutNoCull(Identifier.of("phaze", "tests/skins-stream-parity"));
                ThreeDSkinsReference.render(quads, matrices.peek(), staging.getBuffer(layer), 0x00B00070, 0x000A0003, color);
                ThreeDSkinsReference.Queue queue = new ThreeDSkinsReference.Queue();
                staging.flush(queue.api);
                queue.replay(ignored -> before);
                mesh.render(matrices.peek(), after, 0x00B00070, 0x000A0003, color);
                try (BuiltBuffer oldBuffer = before.endNullable(); BuiltBuffer newBuffer = after.endNullable()) {
                    require((oldBuffer == null) == (newBuffer == null), "Empty meshes have equal output");
                    if (oldBuffer == null) continue;
                    ByteBuffer oldBytes = oldBuffer.getBuffer(), newBytes = newBuffer.getBuffer();
                    require(oldBytes.remaining() == newBytes.remaining(), "Vertex/upload byte counts are identical");
                    // Byte 35 is padding, never consumed by the native entity vertex format.
                    for (int i = 0; i < oldBytes.remaining(); i++) {
                        if (i % 36 != 35) require(oldBytes.get(i) == newBytes.get(i), "Native vertex mismatch at byte " + i);
                    }
                }
            }
        }
    }

    private static void hash(MessageDigest digest, int value) {
        for (int shift = 0; shift < 32; shift += 8) digest.update((byte) (value >>> shift));
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
