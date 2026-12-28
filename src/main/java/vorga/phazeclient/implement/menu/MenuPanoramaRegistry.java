package vorga.phazeclient.implement.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.cache.StartupCache;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipFile;

public final class MenuPanoramaRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(MenuPanoramaRegistry.class);
    private static final String ROOT_DIR = "Phaze";
    private static final String PANORAMAS_DIR = "Panoramas";
    private static final long RESCAN_INTERVAL_MS = 1000L;

    private static final Map<String, CustomPanoramaDescriptor> CUSTOM_PANORAMAS = new LinkedHashMap<>();
    private static final Map<String, RemotePanoramaDescriptor> REMOTE_PANORAMAS = new LinkedHashMap<>();
    private static final ExecutorService PREVIEWS = Executors.newFixedThreadPool(2,
            Thread.ofPlatform().daemon().name("Phaze Panorama Preview ", 1).factory());
    private static final ExecutorService ARCHIVES = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Phaze Panorama Archive").factory());

    private static HttpURLConnection openDownload(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(10000);
        connection.setInstanceFollowRedirects(true);
        connection.setUseCaches(false);
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("HTTP " + status);
            return connection;
        } catch (IOException | RuntimeException error) {
            connection.disconnect();
            throw error;
        }
    }
    private static final PanoramaJobs JOBS = new PanoramaJobs();
    private static final PanoramaCatalog CATALOG = new PanoramaCatalog();
    private static CompletableFuture<Boolean> refresh = CompletableFuture.completedFuture(false);
    private static long lastRefreshCheckMs;
    private static volatile boolean stopped;

    private MenuPanoramaRegistry() {
    }

    static {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client ->
                vorga.phazeclient.core.ShutdownSteps.run("panoramas", () -> close(client)));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:chateau",
                "Chateau",
                "chateau.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/chateau.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/chateau-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:castle",
                "Castle",
                "castle.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/castle.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/castle-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:post_soviet_night",
                "Post-Soviet Night",
                "post-soviet-night.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/post-soviet-night.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v1/post-soviet-night-preview.png"
        ));

        registerRemote(new RemotePanoramaDescriptor(
                "remote:legacy", "Legacy", "legacy-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/legacy-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/legacy-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:classic", "Classic", "classic-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/classic-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/classic-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_13", "1.13", "1-13-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-13-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-13-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_15", "1.15", "1-15-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-15-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-15-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_16", "1.16", "1-16-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-16-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-16-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_17", "1.17", "1-17-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-17-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-17-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_18", "1.18", "1-18-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-18-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-18-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_19", "1.19", "1-19-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-19-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-19-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_19_night", "1.19 Night", "1-19-night-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-19-night-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-19-night-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_20", "1.20 Trails & Tales", "1-20-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-20-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-20-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_20_night", "1.20 Night", "1-20-night-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-20-night-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-20-night-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_21", "1.21", "1-21-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_21_5", "1.21.5 Spring to Life", "1-21-5-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-5-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-5-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_21_6", "1.21.6 Chase the Skies", "1-21-6-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-6-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-6-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_21_9", "1.21.9", "1-21-9-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-9-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-9-panorama-preview.png"
        ));
        registerRemote(new RemotePanoramaDescriptor(
                "remote:mc_1_21_11", "1.21.11 Mounts of Mayhem", "1-21-11-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-11-panorama.zip",
                "https://github.com/Nomadvorga/phaze-client/releases/download/panorama-assets-v2/1-21-11-panorama-preview.png"
        ));
    }

    public static void ensureDirectoryExists() {
        try {
            Files.createDirectories(getPanoramasDirectory());
        } catch (IOException e) {
            System.err.println("[Phaze] failed to create panoramas directory: " + e);
        }
    }

    public static Path getPanoramasDirectory() {
        return FabricLoader.getInstance().getGameDir().resolve(ROOT_DIR).resolve(PANORAMAS_DIR);
    }

    public static synchronized List<MenuUiSettings.PanoramaDescriptor> getAllPresets() {
        maybeRefresh();
        List<MenuUiSettings.PanoramaDescriptor> presets = new ArrayList<>();
        presets.addAll(Arrays.asList(MenuUiSettings.PanoramaPreset.values()));
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) {
            if (!remote.isDownloaded()) {
                presets.add(remote);
            }
        }
        presets.addAll(CUSTOM_PANORAMAS.values());
        return presets;
    }

    public static synchronized MenuUiSettings.PanoramaDescriptor findById(String id) {
        maybeRefresh();
        if (id != null) {
            for (MenuUiSettings.PanoramaPreset preset : MenuUiSettings.PanoramaPreset.values()) {
                if (preset.getId().equalsIgnoreCase(id)) {
                    return preset;
                }
            }
            CustomPanoramaDescriptor custom = CUSTOM_PANORAMAS.get(id.toLowerCase(Locale.ROOT));
            if (custom != null) {
                return custom;
            }
            RemotePanoramaDescriptor remote = REMOTE_PANORAMAS.get(id.toLowerCase(Locale.ROOT));
            if (remote != null) {
                return remote;
            }
        }
        return MenuUiSettings.PanoramaPreset.VANILLA;
    }

    // A ZIP may contain all six names and still have unreadable pixels. Reuse the uploaded cube on success.
    static synchronized CompletableFuture<Boolean> prepareSelection(MenuUiSettings.PanoramaDescriptor preset) {
        if (!(preset instanceof CustomPanoramaDescriptor custom) || CUSTOM_PANORAMAS.get(custom.id) != custom) {
            return CompletableFuture.completedFuture(false);
        }
        MinecraftClient client = MinecraftClient.getInstance();
        custom.ensureFaceTexturesLoaded(client, true);
        custom.loadPreviewTexture(client, true);
        return custom.faceLoad.thenApply(ok -> ok && !custom.closed && !stopped && custom.facesLoaded
                && custom.cubeMapTexture != null && custom.cubeMapTexture.isUploaded());
    }

    static synchronized boolean isDynamicCubeMap(Identifier cubeMapBase) {
        return findByCubeMapBase(cubeMapBase) != null;
    }

    static synchronized boolean prepareDynamicCubeMap(MinecraftClient client, Identifier cubeMapBase) {
        CustomPanoramaDescriptor descriptor = findByCubeMapBase(cubeMapBase);
        if (descriptor == null || stopped) return false;
        descriptor.ensureFaceTexturesLoaded(client);
        return descriptor.facesLoaded && descriptor.cubeMapTexture != null
                && descriptor.cubeMapTexture.isUploaded();
    }

    private static CustomPanoramaDescriptor findByCubeMapBase(Identifier cubeMapBase) {
        if (cubeMapBase == null) {
            return null;
        }
        for (CustomPanoramaDescriptor descriptor : CUSTOM_PANORAMAS.values()) {
            if (cubeMapBase.equals(descriptor.cubeMapBase)) {
                return descriptor;
            }
        }
        return null;
    }

    public static boolean isRemotePanorama(String id) {
        return id != null && REMOTE_PANORAMAS.containsKey(id.toLowerCase(Locale.ROOT));
    }

    public static void activateRemotePanorama(String id) {
        if (id == null) return;
        RemotePanoramaDescriptor remote = REMOTE_PANORAMAS.get(id.toLowerCase(Locale.ROOT));
        if (remote != null) remote.activate();
    }

    private static void registerRemote(RemotePanoramaDescriptor panorama) {
        REMOTE_PANORAMAS.put(panorama.getId().toLowerCase(Locale.ROOT), panorama);
    }

    public static CompletableFuture<List<MenuUiSettings.PanoramaDescriptor>> importArchives(List<Path> paths) {
        List<Path> sources = new ArrayList<>(paths);
        return JOBS.submit(() -> CATALOG.importArchives(sources), result -> {
            installCatalog(result.entries());
            List<MenuUiSettings.PanoramaDescriptor> imported = new ArrayList<>();
            for (String id : result.ids()) {
                // findById falls back to Vanilla, which must never be reported as an import.
                CustomPanoramaDescriptor loaded = CUSTOM_PANORAMAS.get(id);
                if (loaded != null) imported.add(loaded);
            }
            return List.copyOf(imported);
        }, ignored -> {}, true, List.<MenuUiSettings.PanoramaDescriptor>of()).completion();
    }

    public static synchronized CompletableFuture<Boolean> reload() {
        refresh = JOBS.submit(CATALOG::scan, MenuPanoramaRegistry::installCatalog, ignored -> {}, true).completion();
        return refresh;
    }

    private static synchronized void installCatalog(List<PanoramaCatalog.Entry> entries) {
        if (stopped) return;
        MinecraftClient client = MinecraftClient.getInstance();
        Map<String, CustomPanoramaDescriptor> next = new LinkedHashMap<>();
        for (var entry : entries) {
            CustomPanoramaDescriptor existing = CUSTOM_PANORAMAS.get(entry.id());
            next.put(entry.id(), existing != null && existing.archive.equals(entry)
                    ? existing : new CustomPanoramaDescriptor(entry));
        }
        CUSTOM_PANORAMAS.forEach((id, old) -> {
            if (next.get(id) != old) old.close(client);
        });
        CUSTOM_PANORAMAS.clear();
        CUSTOM_PANORAMAS.putAll(next);
        for (var remote : REMOTE_PANORAMAS.values()) {
            remote.installedId = remote.download.installedId(next.keySet());
        }
        lastRefreshCheckMs = System.currentTimeMillis();
        String selected = MenuUiSettings.getInstance().getSelectedPanoramaPresetId();
        for (var panorama : next.values()) {
            if (selected.equalsIgnoreCase(panorama.id)) panorama.ensureFaceTexturesLoaded(client);
            panorama.loadPreviewTexture(client);
        }
    }

    public static synchronized CompletableFuture<Boolean> deleteCustomPanorama(String id) {
        return deleteDisplayedPanorama(id == null ? null : CUSTOM_PANORAMAS.get(id.toLowerCase(Locale.ROOT)));
    }

    static synchronized CompletableFuture<Boolean> deleteDisplayedPanorama(MenuUiSettings.PanoramaDescriptor displayed) {
        if (!(displayed instanceof CustomPanoramaDescriptor panorama) || CUSTOM_PANORAMAS.get(panorama.id) != panorama) {
            return CompletableFuture.completedFuture(false);
        }
        return JOBS.submit(() -> !panorama.closed && panorama.archive.unchanged()
                && Files.deleteIfExists(panorama.archive.path()), deleted -> {
            if (!deleted) {
                reload();
                return false;
            }
            if (!CUSTOM_PANORAMAS.remove(panorama.id, panorama)) return false;
            panorama.close(MinecraftClient.getInstance());
            MenuUiSettings.getInstance().onPanoramaDeleted(panorama.id);
            return true;
        }, ignored -> {}, true, false).completion();
    }

    private static synchronized void close(MinecraftClient client) {
        stopped = true;
        JOBS.close();
        for (CustomPanoramaDescriptor panorama : CUSTOM_PANORAMAS.values()) panorama.close(client);
        CUSTOM_PANORAMAS.clear();
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) remote.close(client);
        PREVIEWS.shutdownNow();
        ARCHIVES.shutdownNow();
    }

    public static synchronized List<Runnable> startupTextureTasks() {
        maybeRefresh();
        MinecraftClient client = MinecraftClient.getInstance();
        List<Runnable> tasks = new ArrayList<>();
        for (MenuUiSettings.PanoramaPreset preset : MenuUiSettings.PanoramaPreset.values()) {
            tasks.add(() -> preset.getRenderer().prepareTextures(client));
        }
        for (CustomPanoramaDescriptor panorama : CUSTOM_PANORAMAS.values()) {
            tasks.add(() -> {
                if (panorama.closed || stopped) return;
                panorama.loadPreviewTexture(client);
                if (panorama.id.equalsIgnoreCase(MenuUiSettings.getInstance().getSelectedPanoramaPresetId())) {
                    panorama.ensureFaceTexturesLoaded(client);
                }
            });
        }
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) {
            tasks.add(() -> remote.loadCachedPreview(client));
        }
        return tasks;
    }

    private static synchronized void maybeRefresh() {
        long now = System.currentTimeMillis();
        if (stopped || !refresh.isDone() || now - lastRefreshCheckMs < RESCAN_INTERVAL_MS) return;
        lastRefreshCheckMs = now;
        refresh = JOBS.submit(CATALOG::scan, MenuPanoramaRegistry::installCatalog).completion();
    }

    private static String sanitizeTextureToken(String text) {
        String safe = text == null ? "panorama" : text.toLowerCase(Locale.ROOT);
        safe = safe.replaceAll("[^a-z0-9._-]", "_");
        while (safe.contains("__")) {
            safe = safe.replace("__", "_");
        }
        if (safe.isEmpty()) {
            safe = "panorama";
        }
        return safe;
    }

    private static String stripZipExtension(String name) {
        if (name == null) return "";
        return name.toLowerCase(Locale.ROOT).endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
    }

    private static final class CustomPanoramaDescriptor implements MenuUiSettings.PanoramaDescriptor {
        private final String id;
        private final String displayName;
        private final PanoramaCatalog.Entry archive;
        private final String textureToken;
        private final Identifier cubeMapBase;
        private final Identifier previewTextureId;

        private MenuPanoramaRenderer renderer;
        private PanoramaTexture previewTexture;
        private PhazeCubeMapTexture cubeMapTexture;
        private int previewTextureSize;
        private boolean facesLoaded;
        private boolean faceLoadAttempted;
        private volatile boolean closed;
        private volatile boolean previewLoading;
        private final PanoramaJobs.Retry previewRetry = new PanoramaJobs.Retry();
        private final PanoramaJobs.Retry faceRetry = new PanoramaJobs.Retry();
        private CompletableFuture<Boolean> faceLoad = CompletableFuture.completedFuture(false);

        private CustomPanoramaDescriptor(PanoramaCatalog.Entry archive) {
            this.archive = archive;
            this.id = archive.id();
            String archiveName = archive.path().getFileName().toString();
            this.displayName = stripZipExtension(archiveName);
            // Punctuation and Unicode names can share both a sanitized stem and a String hash.
            this.textureToken = StartupCache.hash(id.getBytes(StandardCharsets.UTF_8));
            this.cubeMapBase = Identifier.of("phaze", "dynamic/panoramas/" + textureToken + "/panorama");
            this.previewTextureId = Identifier.of("phaze", "dynamic/panoramas/" + textureToken + "/preview");
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public String displayName() {
            return displayName;
        }

        @Override
        public Identifier previewTexture() {
            loadPreviewTexture(MinecraftClient.getInstance());
            return previewTextureId;
        }

        @Override
        public int previewTextureSize() {
            return previewTextureSize;
        }

        @Override
        public int previewCropInset() {
            return 0;
        }

        @Override
        public int previewCropSize() {
            return previewTextureSize;
        }

        @Override
        public MenuPanoramaRenderer getRenderer() {
            if (closed || stopped) return MenuUiSettings.PanoramaPreset.VANILLA.getRenderer();
            ensureFaceTexturesLoaded(MinecraftClient.getInstance());
            if (!facesLoaded) return MenuUiSettings.PanoramaPreset.VANILLA.getRenderer();
            if (renderer == null) {
                renderer = new MenuPanoramaRenderer(cubeMapBase);
            }
            return renderer;
        }

        @Override
        public boolean isCustom() {
            return true;
        }

        @Override
        public boolean hasPreviewTexture() {
            return previewTexture != null;
        }

        void close(MinecraftClient client) {
            if (closed) return;
            closed = true;
            TextureManager textureManager = client != null ? client.getTextureManager() : null;
            if (textureManager != null) {
                textureManager.destroyTexture(cubeMapBase);
                textureManager.destroyTexture(previewTextureId);
            }
            if (previewTexture != null) {
                previewTexture.close();
                previewTexture = null;
            }
            if (cubeMapTexture != null) {
                cubeMapTexture.close();
                cubeMapTexture = null;
            }
            renderer = null;
            facesLoaded = false;
        }

        private void loadPreviewTexture(MinecraftClient client) {
            loadPreviewTexture(client, false);
        }

        private void loadPreviewTexture(MinecraftClient client, boolean manual) {
            if (closed || stopped || previewTexture != null || previewLoading || client == null
                    || client.getTextureManager() == null || !previewRetry.ready(manual)) return;
            previewLoading = true;
            var read = JOBS.submit(this::readPreview, image -> {
                if (closed || stopped) return;
                previewTextureSize = image.getWidth();
                PanoramaTexture texture = PanoramaTexture.uploadBorrowed(previewTextureId, image);
                try {
                    client.getTextureManager().registerTexture(previewTextureId, texture);
                    previewTexture = texture;
                } catch (RuntimeException | Error failure) {
                    texture.close();
                    throw failure;
                }
            }, NativeImage::close, false);
            previewRetry.track(read).thenRun(() -> previewLoading = false);
        }

        private NativeImage readPreview() throws Exception {
            if (closed || stopped) return null;
            Path cacheFile = PanoramaPreviews.previewCacheFile(textureToken, archive.stamp());
            NativeImage cached = archive.readIfUnchanged(() -> PanoramaPreviews.readCachedPreview(cacheFile));
            if (cached != null) return cached;
            NativeImage decoded = archive.readIfUnchanged(this::decodePreview);
            if (decoded == null) return null;
            try {
                PanoramaPreviews.writeCachedPreview(cacheFile, decoded, textureToken);
                return decoded;
            } catch (RuntimeException | Error failure) {
                decoded.close();
                throw failure;
            }
        }

        private NativeImage decodePreview() throws IOException {
            ZipFile zip = new ZipFile(archive.path().toFile());
            return PanoramaPreviews.readAndClose(zip, () -> PanoramaPreviews.readArchive(zip));
        }

        private void ensureFaceTexturesLoaded(MinecraftClient client) {
            ensureFaceTexturesLoaded(client, false);
        }

        private void ensureFaceTexturesLoaded(MinecraftClient client, boolean manual) {
            if (closed || stopped || client == null || client.getTextureManager() == null
                    || (faceLoadAttempted && (facesLoaded || !faceLoad.isDone()))
                    || !faceRetry.ready(manual)) return;
            com.mojang.blaze3d.systems.RenderSystem.assertOnRenderThread();
            var request = JOBS.submit(() -> closed || stopped ? null
                    : archive.readIfUnchanged(() -> PanoramaFaces.decode(archive.path())), images -> {
                if (closed || stopped) return;
                PhazeCubeMapTexture texture = new PhazeCubeMapTexture(cubeMapBase, images);
                try {
                    client.getTextureManager().registerTexture(cubeMapBase, texture);
                    cubeMapTexture = texture;
                    facesLoaded = true;
                } catch (RuntimeException | Error failure) {
                    texture.close();
                    throw failure;
                }
            }, PanoramaFaces::close, true);
            faceLoad = faceRetry.track(request);
            faceLoadAttempted = request.accepted();
        }
    }

    private static final class RemotePanoramaDescriptor implements MenuUiSettings.PanoramaDescriptor {
        private final String id;
        private final String displayName;
        private final PanoramaCatalog.Download download;
        private String installedId;
        private final URI downloadUri;
        private final URI previewUri;
        private final Identifier previewTextureId;
        private final AtomicBoolean downloading = new AtomicBoolean(false);
        private volatile long retryPreviewAtMs;
        private long selectionRequest;
        private final AtomicBoolean previewLoading = new AtomicBoolean(false);
        private final AtomicLong downloadedBytes = new AtomicLong();
        private volatile long totalBytes = -1L;
        private volatile PanoramaTexture previewTexture;
        private NativeImage pendingPreview;

        private RemotePanoramaDescriptor(String id, String displayName, String archiveName, String downloadUrl, String previewUrl) {
            this.id = id;
            this.displayName = displayName;
            this.download = new PanoramaCatalog.Download(archiveName);
            this.downloadUri = URI.create(downloadUrl);
            this.previewUri = URI.create(previewUrl);
            this.previewTextureId = Identifier.of("phaze", "dynamic/remote-panoramas/" + sanitizeTextureToken(id) + "/preview");
        }

        @Override public String getId() { return id; }
        @Override public String displayName() { return displayName; }
        @Override public Identifier previewTexture() { ensurePreview(); return previewTextureId; }
        @Override public int previewTextureSize() { return 1; }
        @Override public int previewCropInset() { return 0; }
        @Override public int previewCropSize() { return 1; }
        @Override public MenuPanoramaRenderer getRenderer() { return MenuUiSettings.PanoramaPreset.VANILLA.getRenderer(); }
        @Override public boolean isRemote() { return true; }
        @Override public boolean isDownloading() { return downloading.get(); }
        @Override public boolean hasPreviewTexture() { return previewTexture != null; }
        @Override public float downloadProgress() {
            long total = totalBytes;
            return total > 0L ? Math.min(1.0F, downloadedBytes.get() / (float) total) : 0.0F;
        }

        private boolean isDownloaded() {
            return installedId != null && CUSTOM_PANORAMAS.containsKey(installedId);
        }

        private void ensurePreview() {
            if (stopped || previewTexture != null || System.currentTimeMillis() < retryPreviewAtMs) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null || !previewLoading.compareAndSet(false, true)) return;
            PREVIEWS.execute(() -> {
                if (stopped) return;
                try {
                    Path cacheFile = PanoramaPreviews.previewCacheFile(sanitizeTextureToken(id), 0L);
                    NativeImage image = PanoramaPreviews.readCachedPreview(cacheFile);
                    if (image == null) {
                        HttpURLConnection connection = openDownload(previewUri);
                        image = PanoramaPreviews.prepare(PanoramaPreviews.readAndClose(connection::disconnect,
                                () -> PanoramaPreviews.readImage(connection.getInputStream())));
                        PanoramaPreviews.writeCachedPreview(cacheFile, image, sanitizeTextureToken(id));
                    }
                    installPreview(client, image);
                } catch (IOException | RuntimeException error) {
                    retryPreviewAtMs = System.currentTimeMillis() + 60_000L;
                    previewLoading.set(false);
                    if (!stopped) System.err.println("[Phaze] preview " + id + " failed: " + error);
                }
            });
        }

        private void loadCachedPreview(MinecraftClient client) {
            if (stopped || previewTexture != null || client == null || client.getTextureManager() == null) return;
            if (!previewLoading.compareAndSet(false, true)) return;
            PREVIEWS.execute(() -> {
                try {
                    if (stopped) return;
                    Path path = PanoramaPreviews.previewCacheFile(sanitizeTextureToken(id), 0L);
                    NativeImage image = PanoramaPreviews.readCachedPreview(path);
                    if (image != null) installPreview(client, image);
                    else previewLoading.set(false);
                } catch (RuntimeException error) {
                    previewLoading.set(false);
                    LOG.debug("Cannot read cached panorama preview {}", id, error);
                }
            });
        }

        private synchronized void installPreview(MinecraftClient client, NativeImage image) {
            if (stopped || previewTexture != null || pendingPreview != null) {
                image.close();
                previewLoading.set(false);
                return;
            }
            pendingPreview = image;
            try {
                client.execute(() -> uploadPendingPreview(client));
            } catch (Throwable error) {
                if (pendingPreview != null) pendingPreview.close();
                pendingPreview = null;
                previewLoading.set(false);
                System.err.println("[Phaze] remote panorama preview scheduling failed: " + error);
            }
        }

        private synchronized void uploadPendingPreview(MinecraftClient client) {
            NativeImage image = pendingPreview;
            pendingPreview = null;
            if (image == null) return;
            PanoramaTexture texture = null;
            try {
                if (stopped || previewTexture != null || client.getTextureManager() == null) {
                    image.close();
                    return;
                }
                texture = PanoramaTexture.upload(previewTextureId, image);
                client.getTextureManager().registerTexture(previewTextureId, texture);
                previewTexture = texture;
            } catch (Throwable error) {
                if (texture != null) texture.close();
                System.err.println("[Phaze] remote panorama preview registration failed: " + error);
            } finally {
                previewLoading.set(false);
            }
        }

        private synchronized void close(MinecraftClient client) {
            if (pendingPreview != null) {
                pendingPreview.close();
                pendingPreview = null;
            }
            TextureManager textureManager = client != null ? client.getTextureManager() : null;
            if (textureManager != null) textureManager.destroyTexture(previewTextureId);
            if (previewTexture != null) {
                previewTexture.close();
                previewTexture = null;
            }
            previewLoading.set(false);
        }

        private void activate() {
            if (stopped) return;
            selectionRequest = MenuUiSettings.getInstance().beginPanoramaSelection();
            Path directory = getPanoramasDirectory();
            if (!downloading.compareAndSet(false, true)) return;
            downloadedBytes.set(0L);
            totalBytes = -1L;

            ARCHIVES.execute(() -> {
                Path temporary = null;
                HttpURLConnection connection = null;
                try {
                    if (stopped) return;
                    Files.createDirectories(directory);
                    Path existing = download.existing(directory);
                    if (existing != null) {
                        selectDownloaded(existing);
                        return;
                    }
                    connection = openDownload(downloadUri);
                    totalBytes = connection.getContentLengthLong();
                    temporary = Files.createTempFile(directory, "panorama-", ".part");
                    try (InputStream input = connection.getInputStream();
                         OutputStream output = Files.newOutputStream(temporary)) {
                        byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = input.read(buffer)) >= 0) {
                            if (stopped) throw new IOException("client stopped");
                            output.write(buffer, 0, read);
                            downloadedBytes.addAndGet(read);
                        }
                    }
                    if (totalBytes >= 0 && totalBytes != downloadedBytes.get()) throw new IOException("incomplete panorama");
                    if (stopped) return;
                    selectDownloaded(download.publish(temporary, directory));
                } catch (IOException | RuntimeException error) {
                    if (!stopped) System.err.println("[Phaze] remote panorama download failed: " + error);
                } finally {
                    PanoramaArchive.discard(temporary);
                    if (connection != null) connection.disconnect();
                    downloading.set(false);
                }
            });
        }

        private void selectDownloaded(Path published) {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null) return;
            String customId = PanoramaCatalog.idForArchiveName(published.getFileName().toString());
            client.execute(() -> {
                if (stopped) return;
                long request = selectionRequest;
                reload().thenAccept(success -> {
                    if (success) MenuUiSettings.getInstance().completePanoramaSelection(request, CUSTOM_PANORAMAS.get(customId));
                });
            });
        }
    }
}
