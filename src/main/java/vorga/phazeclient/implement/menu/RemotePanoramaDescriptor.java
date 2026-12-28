package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.util.Identifier;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** A remote card fetches previews independently of explicit full-archive selections. */
final class RemotePanoramaDescriptor implements MenuUiSettings.PanoramaDescriptor {
    private static final long RETRY_MS = 60_000L;
    private final PanoramaRemoteCatalog.Preset preset;
    private final PanoramaCatalog.Download download;
    private final PanoramaTextures textures;
    private final PanoramaJobs previews;
    private final PanoramaJobs archives;
    private final AtomicBoolean previewLoading = new AtomicBoolean();
    private final AtomicBoolean downloading = new AtomicBoolean();
    private volatile long retryPreviewAtMs;
    private volatile PanoramaDownloads.Progress progress = new PanoramaDownloads.Progress();
    private long selectionRequest;
    private String installedId;

    RemotePanoramaDescriptor(PanoramaRemoteCatalog.Preset preset, PanoramaJobs previews, PanoramaJobs archives) {
        this.preset = preset;
        this.previews = previews;
        this.archives = archives;
        download = new PanoramaCatalog.Download(preset.archiveName());
        textures = PanoramaTextures.remote(preset.id());
    }

    @Override public String getId() { return preset.id(); }
    @Override public String displayName() { return preset.name(); }
    @Override public int previewTextureSize() { return 1; }
    @Override public int previewCropInset() { return 0; }
    @Override public int previewCropSize() { return 1; }
    @Override public MenuPanoramaRenderer getRenderer() { return MenuUiSettings.PanoramaPreset.VANILLA.getRenderer(); }
    @Override public boolean isRemote() { return true; }
    @Override public boolean isDownloading() { return downloading.get(); }
    @Override public boolean hasPreviewTexture() { return textures.hasPreview(); }
    @Override public float downloadProgress() { return progress.fraction(); }

    @Override public Identifier previewTexture() {
        loadPreview(MinecraftClient.getInstance(), false);
        return textures.previewId;
    }

    void updateInstalled(Set<String> ids) {
        installedId = download.installedId(ids);
    }

    boolean isDownloaded() {
        return installedId != null;
    }

    void loadPreview(MinecraftClient client, boolean cachedOnly) {
        if (textures.closed() || textures.hasPreview() || client == null || client.getTextureManager() == null
                || (!cachedOnly && System.currentTimeMillis() < retryPreviewAtMs)
                || !previewLoading.compareAndSet(false, true)) return;

        var request = previews.submit(
                () -> textures.closed() ? null : PanoramaDownloads.preview(textures.token, preset.previewUri(), cachedOnly),
                image -> textures.installPreview(client.getTextureManager(), image),
                NativeImage::close, false, false);
        request.completion().thenAccept(success -> {
            // A startup cache miss must never delay the first visible request.
            if (!success && !cachedOnly) retryPreviewAtMs = System.currentTimeMillis() + (request.accepted() ? RETRY_MS : 1000);
            previewLoading.set(false);
        });
    }

    void activate(Path directory) {
        if (textures.closed()) return;
        selectionRequest = MenuUiSettings.getInstance().beginPanoramaSelection();
        if (!downloading.compareAndSet(false, true)) return;
        var transfer = new PanoramaDownloads.Progress();
        progress = transfer;
        archives.submit(
                () -> textures.closed() ? null : PanoramaDownloads.archive(directory, download, preset.archiveUri(), transfer),
                published -> {
                    if (!textures.closed()) MenuPanoramaRegistry.selectDownloaded(selectionRequest, published);
                }).completion().thenRun(() -> downloading.set(false));
    }

    void close(MinecraftClient client) {
        progress.cancel();
        textures.close(client != null ? client.getTextureManager() : null);
    }
}
