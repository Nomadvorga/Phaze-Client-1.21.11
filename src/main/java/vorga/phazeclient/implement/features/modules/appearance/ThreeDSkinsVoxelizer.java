package vorga.phazeclient.implement.features.modules.appearance;

import vorga.phazeclient.api.system.logging.FailureNotice;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class ThreeDSkinsVoxelizer {
    public record VoxelVertex(float x, float y, float z, float u, float v) {}
    public record VoxelQuad(VoxelVertex[] vertices, Vector3f normal) {}

    public static final class BakedSkinLayers {
        public final ThreeDSkinsMesh hat, jacket, leftSleeveWide, leftSleeveSlim;
        public final ThreeDSkinsMesh rightSleeveWide, rightSleeveSlim, leftPants, rightPants;
        private final int packedBytes;
        private final boolean any;

        private BakedSkinLayers(SkinSource source) {
            byte[] image = source.alpha;
            hat = SkinLayerGeometry.build(image, 8, 8, 8, -4, 0, -4, 32, 0).translated(0, -7.4f, 0);
            jacket = SkinLayerGeometry.build(image, 8, 12, 4, -4, 0, -2, 16, 32);
            rightSleeveWide = SkinLayerGeometry.build(image, 4, 12, 4, -2, -2, -2, 40, 32);
            rightSleeveSlim = SkinLayerGeometry.build(image, 3, 12, 4, -1.5f, -2, -2, 40, 32);
            leftSleeveWide = SkinLayerGeometry.build(image, 4, 12, 4, -2, -2, -2, 48, 48);
            leftSleeveSlim = SkinLayerGeometry.build(image, 3, 12, 4, -1.5f, -2, -2, 48, 48);
            rightPants = SkinLayerGeometry.build(image, 4, 12, 4, -2, 0, -2, 0, 32);
            leftPants = SkinLayerGeometry.build(image, 4, 12, 4, -2, 0, -2, 0, 48);
            packedBytes = hat.packedBytes() + jacket.packedBytes() + rightSleeveWide.packedBytes()
                    + rightSleeveSlim.packedBytes() + leftSleeveWide.packedBytes() + leftSleeveSlim.packedBytes()
                    + rightPants.packedBytes() + leftPants.packedBytes();
            boolean visible = false;
            for (byte alpha : image) visible |= alpha != 0;
            any = visible;
        }

        public boolean hasAny() { return any; }
    }

    private static final int RETRY_LIMIT = 4096, SOURCE_LIMIT = 4096, MESH_LIMIT = 512;
    private static final long MESH_BYTE_LIMIT = 96L * 1024 * 1024, RETRY_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final Map<Identifier, SkinSource> SOURCES = new LinkedHashMap<>(16, .75f, true);
    private static final Map<Identifier, Long> RETRIES = new LinkedHashMap<>(16, .75f, true);
    private static final Map<SkinSource, BakedSkinLayers> MESHES = new LinkedHashMap<>(16, .75f, true);
    private static long meshBytes;

    private record SkinSource(byte[] alpha, int hash) {
        SkinSource(byte[] alpha) { this(alpha, Arrays.hashCode(alpha)); }
        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            return this == other || other instanceof SkinSource source && Arrays.equals(alpha, source.alpha);
        }
    }

    private ThreeDSkinsVoxelizer() {}

    public static synchronized void clearCache() { MESHES.clear(); meshBytes = 0; }

    public static synchronized BakedSkinLayers get(Identifier id) {
        if (id == null) return null;
        SkinSource source = SOURCES.get(id);
        if (source != null) return bakeSource(source);
        var client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || !client.isOnThread()) return null;
        try {
            var texture = client.getTextureManager().getTexture(id);
            if (texture instanceof net.minecraft.client.texture.NativeImageBackedTexture dynamic) {
                capture(id, dynamic.getImage());
                source = SOURCES.get(id);
                if (source != null) return bakeSource(source);
            }
        } catch (RuntimeException failure) {
            FailureNotice.SKIN_TEXTURE.warnOnce(failure);
        }
        long now = System.nanoTime();
        Long retry = RETRIES.get(id);
        if (retry != null && now - retry < RETRY_NANOS) return null;
        RETRIES.put(id, now);
        trim(RETRIES, RETRY_LIMIT);
        try {
            var resource = client.getResourceManager().getResource(id);
            if (resource.isPresent()) {
                try (var input = resource.get().getInputStream(); NativeImage image = NativeImage.read(input)) {
                    capture(id, image);
                    source = SOURCES.get(id);
                    if (source != null) return bakeSource(source);
                }
            }
        } catch (java.io.IOException | RuntimeException failure) {
            FailureNotice.SKIN_RESOURCE.warnOnce(failure);
        }
        return null;
    }

    public static synchronized void capture(Identifier id, NativeImage image) {
        if (id == null || image == null) return;
        try {
            if (image.getWidth() != 64 || image.getHeight() != 64 || image.getFormat() != NativeImage.Format.RGBA) {
                // Reject the replacement without resetting the resource retry timer every render frame.
                SOURCES.remove(id);
                return;
            }
            byte[] alpha = new byte[4096];
            for (int v = 0; v < 64; v++) for (int u = 0; u < 64; u++) {
                int opacity = image.getColorArgb(u, v) >>> 24;
                alpha[v * 64 + u] = (byte) (opacity == 255 ? 255 : opacity == 0 ? 0 : 1);
            }
            SkinSource next = new SkinSource(alpha);
            if (!next.equals(SOURCES.get(id))) SOURCES.put(id, next);
            trim(SOURCES, SOURCE_LIMIT);
            RETRIES.remove(id);
        } catch (RuntimeException failure) {
            SOURCES.remove(id);
            FailureNotice.SKIN_CAPTURE.warnOnce(failure);
        }
    }

    public static synchronized void bake(Identifier id, NativeImage image) {
        capture(id, image);
        SkinSource source = SOURCES.get(id);
        if (source != null) bakeSource(source);
    }

    private static BakedSkinLayers bakeSource(SkinSource source) {
        BakedSkinLayers existing = MESHES.get(source);
        if (existing != null) return existing;
        BakedSkinLayers layers = new BakedSkinLayers(source);
        MESHES.put(source, layers);
        meshBytes += layers.packedBytes;
        while (MESHES.size() > MESH_LIMIT || meshBytes > MESH_BYTE_LIMIT) {
            var iterator = MESHES.entrySet().iterator();
            meshBytes -= iterator.next().getValue().packedBytes;
            iterator.remove();
        }
        return layers;
    }

    private static void trim(Map<?, ?> cache, int limit) {
        while (cache.size() > limit) cache.remove(cache.keySet().iterator().next());
    }
}
