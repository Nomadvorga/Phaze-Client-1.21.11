package vorga.phazeclient.implement.menu;

import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.cache.StartupCache;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Client-thread owner of registered GPU resources. The worker only reads the closed flag. */
final class PanoramaTextures {
    final String token;
    final Identifier previewId;
    final Identifier cubeBase;
    private PanoramaTexture preview;
    private PhazeCubeMapTexture cube;
    private int previewSize;
    private volatile boolean closed;

    static PanoramaTextures local(String id) {
        // Unicode and punctuation can collide both in a sanitized name and in String.hashCode().
        return new PanoramaTextures(StartupCache.hash(id.getBytes(StandardCharsets.UTF_8)), false);
    }

    static PanoramaTextures remote(String id) {
        return new PanoramaTextures(id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_")
                .replaceAll("_+", "_"), true);
    }

    private PanoramaTextures(String token, boolean remote) {
        this.token = token;
        String prefix = (remote ? "dynamic/remote-panoramas/" : "dynamic/panoramas/") + token + "/";
        previewId = Identifier.of("phaze", prefix + "preview");
        cubeBase = remote ? null : Identifier.of("phaze", prefix + "panorama");
    }

    boolean closed() { return closed; }
    int previewSize() { return previewSize; }
    boolean hasPreview() { return preview != null && preview.isUploaded(); }
    boolean hasCube() { return cube != null && cube.isUploaded(); }

    boolean installPreview(TextureManager manager, NativeImage pixels) {
        if (closed || manager == null || hasPreview()) return false;
        preview = register(manager, previewId, PanoramaTexture.uploadBorrowed(previewId, pixels));
        previewSize = pixels.getWidth();
        return true;
    }

    boolean installCube(TextureManager manager, PanoramaFaces faces) {
        if (closed || manager == null || cubeBase == null || hasCube()) return false;
        cube = register(manager, cubeBase, new PhazeCubeMapTexture(cubeBase, faces));
        return true;
    }

    private static <T extends AbstractTexture> T register(TextureManager manager, Identifier id, T texture) {
        try {
            manager.registerTexture(id, texture);
            return texture;
        } catch (RuntimeException | Error failure) {
            texture.close();
            throw failure;
        }
    }

    void close(TextureManager manager) {
        if (closed) return;
        closed = true;
        try {
            if (hasCube()) destroy(manager, cubeBase, cube);
        } finally {
            cube = null;
            var oldPreview = preview;
            preview = null;
            if (oldPreview != null && oldPreview.isUploaded()) destroy(manager, previewId, oldPreview);
        }
    }

    private static void destroy(TextureManager manager, Identifier id, AbstractTexture texture) {
        // TextureManager closes registered textures when removing them.
        if (manager != null) manager.destroyTexture(id);
        else texture.close();
    }
}
