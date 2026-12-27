package vorga.phazeclient.implement.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.system.cache.ClientAssetCache;

import vorga.phazeclient.mixins.NativeImageGetColorInvoker;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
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
    private static final ExecutorService FACE_DECODERS = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())), action -> {
                Thread thread = new Thread(action, "Phaze Panorama Decoder");
                thread.setDaemon(true);
                return thread;
            });

    private static volatile boolean loaded = false;
    private static volatile long lastFolderSignature = Long.MIN_VALUE;
    private static volatile long lastRefreshCheckMs = 0L;
    private static volatile boolean stopped;
    private static volatile int remoteStateEpoch;

    private MenuPanoramaRegistry() {
    }

    static {
        ClientLifecycleEvents.CLIENT_STOPPING.register(MenuPanoramaRegistry::close);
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

    public static synchronized void ensureDirectoryExists() {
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

    public static synchronized List<MenuUiSettings.PanoramaDescriptor> importArchives(List<Path> paths) {
        ensureDirectoryExists();
        List<String> importedIds = new ArrayList<>();
        for (Path path : paths) {
            if (path == null || !Files.isRegularFile(path)) continue;
            String fileName = path.getFileName().toString();
            if (!fileName.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;

            try {
                Path target = resolveImportTarget(path);
                Path sourceAbsolute = path.toAbsolutePath().normalize();
                Path targetAbsolute = target.toAbsolutePath().normalize();
                if (!sourceAbsolute.equals(targetAbsolute)) {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
                importedIds.add(customIdForArchiveName(target.getFileName().toString()));
            } catch (Throwable t) {
                System.err.println("[Phaze] failed to import panorama archive " + path + ": " + t);
            }
        }

        if (importedIds.isEmpty()) {
            return List.of();
        }

        reload();
        List<MenuUiSettings.PanoramaDescriptor> imported = new ArrayList<>();
        for (String id : importedIds) {
            // findById falls back to Vanilla. An invalid ZIP must not reset the user's selection.
            CustomPanoramaDescriptor loaded = CUSTOM_PANORAMAS.get(id);
            if (loaded != null) imported.add(loaded);
        }
        return imported;
    }

    public static synchronized void reload() {
        if (stopped) return;
        remoteStateEpoch++;
        ensureDirectoryExists();
        MinecraftClient client = MinecraftClient.getInstance();
        List<Path> archives = listArchives();
        Map<String, CustomPanoramaDescriptor> next = new LinkedHashMap<>();

        for (Path archive : archives) {
            String fileName = archive.getFileName().toString();
            String id = customIdForArchiveName(fileName).toLowerCase(Locale.ROOT);
            CustomPanoramaDescriptor existing = CUSTOM_PANORAMAS.get(id);
            long stamp = archiveStamp(archive);

            if (existing != null && existing.archiveStamp == stamp) {
                next.put(id, existing);
                continue;
            }
            if (existing != null) {
                existing.close(client);
            }
            try {
                CustomPanoramaDescriptor panorama = CustomPanoramaDescriptor.load(archive, client);
                panorama.archiveStamp = stamp;
                next.put(panorama.getId().toLowerCase(Locale.ROOT), panorama);
            } catch (Throwable t) {
                System.err.println("[Phaze] skipped invalid panorama archive " + fileName + ": " + t.getMessage());
            }
        }

        for (Map.Entry<String, CustomPanoramaDescriptor> entry : CUSTOM_PANORAMAS.entrySet()) {
            if (!next.containsKey(entry.getKey())) {
                entry.getValue().close(client);
            }
        }
        CUSTOM_PANORAMAS.clear();
        CUSTOM_PANORAMAS.putAll(next);

        loaded = true;
        lastFolderSignature = computeFolderSignature(archives);
        lastRefreshCheckMs = System.currentTimeMillis();
    }

    private static long archiveStamp(Path archive) {
        try {
            return mix(Files.size(archive), Files.getLastModifiedTime(archive).toMillis());
        } catch (IOException e) {
            return Long.MIN_VALUE;
        }
    }

    public static synchronized boolean deleteCustomPanorama(String id) {
        return deleteCustomPanorama(id, null);
    }

    static synchronized boolean deleteDisplayedPanorama(MenuUiSettings.PanoramaDescriptor displayed) {
        return displayed != null && displayed.isCustom() && deleteCustomPanorama(displayed.getId(), displayed);
    }

    private static boolean deleteCustomPanorama(String id, MenuUiSettings.PanoramaDescriptor displayed) {
        maybeRefresh();
        if (id == null) {
            return false;
        }

        String normalizedId = id.toLowerCase(Locale.ROOT);
        CustomPanoramaDescriptor panorama = CUSTOM_PANORAMAS.get(normalizedId);
        if (panorama == null) return false;
        if (displayed != null) {
            // A background refresh may have replaced the same archive name since the last frame.
            if (panorama != displayed) return false;
            long stamp = archiveStamp(panorama.archivePath);
            if (stamp == Long.MIN_VALUE || stamp != panorama.archiveStamp) {
                reload();
                return false;
            }
        }

        MinecraftClient client = MinecraftClient.getInstance();
        try {
            boolean deleted = Files.deleteIfExists(panorama.archivePath);
            if (!deleted) return false;
            remoteStateEpoch++;
            CUSTOM_PANORAMAS.remove(normalizedId);
            panorama.close(client);
            List<Path> archives = listArchives();
            lastFolderSignature = computeFolderSignature(archives);
            lastRefreshCheckMs = System.currentTimeMillis();
            loaded = true;
            return true;
        } catch (IOException e) {
            System.err.println("[Phaze] failed to delete panorama archive " + panorama.archivePath.getFileName() + ": " + e);
            return false;
        }
    }

    private static synchronized void close(MinecraftClient client) {
        stopped = true;
        for (CustomPanoramaDescriptor panorama : CUSTOM_PANORAMAS.values()) {
            panorama.close(client);
        }
        CUSTOM_PANORAMAS.clear();
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) remote.close(client);
        PREVIEWS.shutdownNow();
        ARCHIVES.shutdownNow();
        FACE_DECODERS.shutdown();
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
                if (panorama.previewTexture == null) panorama.loadPreviewTexture(client);
                panorama.getRenderer().prepareTextures(client);
            });
        }
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) {
            tasks.add(() -> remote.loadCachedPreview(client));
        }
        return tasks;
    }

    private static synchronized void maybeRefresh() {
        if (stopped) return;
        long now = System.currentTimeMillis();
        if (!loaded) {
            reload();
            return;
        }
        if (now - lastRefreshCheckMs < RESCAN_INTERVAL_MS) {
            return;
        }

        List<Path> archives = listArchives();
        long signature = computeFolderSignature(archives);
        lastRefreshCheckMs = now;
        if (signature != lastFolderSignature) {
            reload();
        }
    }

    private static Path resolveImportTarget(Path source) throws IOException {
        Path directory = getPanoramasDirectory();
        Path sourceAbsolute = source.toAbsolutePath().normalize();
        if (sourceAbsolute.getParent() != null && sourceAbsolute.getParent().equals(directory.toAbsolutePath().normalize())) {
            return sourceAbsolute;
        }

        String originalName = sanitizeArchiveFileName(source.getFileName().toString());
        String baseName = originalName;
        String extension = ".zip";
        int dot = originalName.toLowerCase(Locale.ROOT).lastIndexOf(".zip");
        if (dot >= 0) {
            baseName = originalName.substring(0, dot);
        }

        Path candidate = directory.resolve(originalName);
        int index = 2;
        while (Files.exists(candidate)) {
            candidate = directory.resolve(baseName + " (" + index++ + ")" + extension);
        }
        return candidate;
    }

    private static String sanitizeArchiveFileName(String fileName) {
        String safe = fileName == null ? "panorama.zip" : fileName.trim();
        if (safe.isEmpty()) safe = "panorama.zip";
        safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!safe.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            safe = safe + ".zip";
        }
        return safe;
    }

    private static List<Path> listArchives() {
        ensureDirectoryExists();
        List<Path> archives = new ArrayList<>();
        try (var stream = Files.list(getPanoramasDirectory())) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .forEach(archives::add);
        } catch (IOException e) {
            System.err.println("[Phaze] failed to list panoramas: " + e);
        }
        return archives;
    }

    private static long computeFolderSignature(List<Path> archives) {
        long signature = 1469598103934665603L;
        for (Path archive : archives) {
            try {
                FileTime modified = Files.getLastModifiedTime(archive);
                signature = mix(signature, archive.getFileName().toString().toLowerCase(Locale.ROOT).hashCode());
                signature = mix(signature, Files.size(archive));
                signature = mix(signature, modified.toMillis());
            } catch (IOException e) {
                signature = mix(signature, archive.getFileName().toString().hashCode());
            }
        }
        return signature;
    }

    private static long mix(long current, long value) {
        return (current ^ value) * 1099511628211L;
    }

    private static String customIdForArchiveName(String archiveName) {
        return "custom:" + archiveName.toLowerCase(Locale.ROOT);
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

    private static ZipEntry findEntryIgnoreCase(ZipFile zip, String entryName) {
        String target = entryName.toLowerCase(Locale.ROOT);
        return zip.stream()
                .filter(entry -> !entry.isDirectory())
                .filter(entry -> entry.getName().toLowerCase(Locale.ROOT).equals(target))
                .findFirst()
                .orElse(null);
    }

    private static final int PREVIEW_CACHE_SIZE = 256;
    private static Path previewCacheDirectory() {
        return ClientAssetCache.get().directory().resolve("panoramas");
    }

    private static Path previewCacheFile(String token, long stamp) {
        return previewCacheDirectory().resolve(token + "_" + ClientAssetCache.get().build()
                + "_" + Long.toHexString(stamp) + ".png");
    }

    private static void deleteCacheFile(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException | SecurityException error) {
            LOG.debug("Cannot remove panorama cache file {}", path, error);
        }
    }

    private static NativeImage readCachedPreview(Path cacheFile) {
        if (!Files.isRegularFile(cacheFile)) {
            return null;
        }
        try (InputStream input = Files.newInputStream(cacheFile)) {
            return NativeImage.read(input);
        } catch (IOException | RuntimeException error) {
            LOG.debug("Discarding unreadable panorama preview {}", cacheFile, error);
            deleteCacheFile(cacheFile);
            return null;
        }
    }

    private static void writeCachedPreview(Path cacheFile, NativeImage image, String token) {
        Path temporary = null;
        try {
            Files.createDirectories(cacheFile.getParent());
            temporary = Files.createTempFile(cacheFile.getParent(), "preview-", ".tmp");
            image.writeTo(temporary);
            try {
                Files.move(temporary, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, cacheFile, StandardCopyOption.REPLACE_EXISTING);
            }
            try (var stream = Files.list(cacheFile.getParent())) {
                stream.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().startsWith(token + "_"))
                        .filter(path -> !path.equals(cacheFile))
                        .forEach(MenuPanoramaRegistry::deleteCacheFile);
            }
            ClientAssetCache.get().trim();
        } catch (IOException | RuntimeException error) {
            LOG.debug("Cannot cache panorama preview {}", cacheFile, error);
        } finally {
            if (temporary != null) deleteCacheFile(temporary);
        }
    }

    private static NativeImage downscaleSquare(NativeImage source, int target) {
        int size = Math.min(source.getWidth(), source.getHeight());
        if (size <= target) {
            return source;
        }
        NativeImage out = null;
        try {
            out = new NativeImage(target, target, false);
            NativeImageGetColorInvoker reader = (NativeImageGetColorInvoker) (Object) source;
            int block = size / target;
            int blockPixels = block * block;

            for (int y = 0; y < target; y++) {
                for (int x = 0; x < target; x++) {
                    long a = 0L, b = 0L, g = 0L, r = 0L;
                    int baseX = x * block;
                    int baseY = y * block;
                    for (int dy = 0; dy < block; dy++) {
                        for (int dx = 0; dx < block; dx++) {
                            int color = reader.phaze$invokeGetColor(baseX + dx, baseY + dy);
                            a += (color >>> 24) & 0xFF;
                            b += (color >>> 16) & 0xFF;
                            g += (color >>> 8) & 0xFF;
                            r += color & 0xFF;
                        }
                    }
                    out.setColor(x, y, (int) ((a / blockPixels) << 24
                            | (b / blockPixels) << 16
                            | (g / blockPixels) << 8
                            | (r / blockPixels)));
                }
            }
            source.close();
            return out;
        } catch (Throwable failure) {
            source.close();
            if (out != null) out.close();
            throw failure;
        }
    }

    private static NativeImage cropToSquare(NativeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int size = Math.max(1, Math.min(width, height));
        if (width == size && height == size) {
            return image;
        }
        int offsetX = Math.max(0, (width - size) / 2);
        int offsetY = Math.max(0, (height - size) / 2);
        try (image) {
            NativeImage square = new NativeImage(size, size, false);
            try {
                image.copyRect(square, offsetX, offsetY, 0, 0, size, size, false, false);
                return square;
            } catch (Throwable failure) {
                square.close();
                throw failure;
            }
        }
    }

    private static final class CustomPanoramaDescriptor implements MenuUiSettings.PanoramaDescriptor {
        private final String id;
        private final String displayName;
        private final Path archivePath;
        private final Identifier cubeMapBase;
        private final Identifier previewTextureId;

        private MenuPanoramaRenderer renderer;
        private PanoramaTexture previewTexture;
        private PhazeCubeMapTexture cubeMapTexture;
        private int previewTextureSize;
        private boolean facesLoaded;
        private boolean faceLoadAttempted;
        private boolean closed;
        private long archiveStamp = Long.MIN_VALUE;

        private CustomPanoramaDescriptor(String id,
                                         String displayName,
                                         Path archivePath,
                                         Identifier cubeMapBase,
                                         Identifier previewTextureId) {
            this.id = id;
            this.displayName = displayName;
            this.archivePath = archivePath;
            this.cubeMapBase = cubeMapBase;
            this.previewTextureId = previewTextureId;
        }

        static CustomPanoramaDescriptor load(Path archivePath, MinecraftClient client) throws IOException {
            String archiveName = archivePath.getFileName().toString();
            String displayName = stripZipExtension(archiveName);
            String textureToken = sanitizeTextureToken(displayName) + "_" + Integer.toHexString(archiveName.toLowerCase(Locale.ROOT).hashCode());
            Identifier cubeMapBase = Identifier.of("phaze", "dynamic/panoramas/" + textureToken + "/panorama");
            Identifier previewTextureId = Identifier.of("phaze", "dynamic/panoramas/" + textureToken + "/preview");
            CustomPanoramaDescriptor descriptor = new CustomPanoramaDescriptor(
                    customIdForArchiveName(archiveName),
                    displayName,
                    archivePath,
                    cubeMapBase,
                    previewTextureId
            );
            descriptor.archiveStamp = archiveStamp(archivePath);
            descriptor.validateArchive();
            descriptor.loadPreviewTexture(client);
            return descriptor;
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

        private void validateArchive() throws IOException {
            try (ZipFile zip = new ZipFile(archivePath.toFile())) {
                for (int i = 0; i < 6; i++) {
                    if (findEntryIgnoreCase(zip, "panorama_" + i + ".png") == null) {
                        throw new IOException("missing panorama_" + i + ".png");
                    }
                }
            }
        }

        private void loadPreviewTexture(MinecraftClient client) {
            if (closed || stopped || previewTexture != null) return;
            if (client == null || client.getTextureManager() == null) {
                previewTextureSize = 256;
                return;
            }

            String token = sanitizeTextureToken(stripZipExtension(archivePath.getFileName().toString()))
                    + "_" + Integer.toHexString(id.hashCode());
            Path cacheFile = previewCacheFile(token, archiveStamp);
            NativeImage cached = readCachedPreview(cacheFile);
            if (cached != null) {
                previewTextureSize = Math.max(1, cached.getWidth());
                registerPreview(client, cached);
                return;
            }

            try (ZipFile zip = new ZipFile(archivePath.toFile())) {
                ZipEntry previewEntry = findEntryIgnoreCase(zip, "icon.png");
                boolean usePanoramaFace = previewEntry == null;
                if (!usePanoramaFace) {
                    try (InputStream input = zip.getInputStream(previewEntry)) {
                        NativeImage icon = NativeImage.read(input);
                        usePanoramaFace = icon.getWidth() <= 1 || icon.getHeight() <= 1;
                        icon.close();
                    }
                }
                if (usePanoramaFace) previewEntry = findEntryIgnoreCase(zip, "panorama_0.png");
                if (previewEntry == null) {
                    throw new IOException("missing icon.png and panorama_0.png");
                }

                try (InputStream input = zip.getInputStream(previewEntry)) {
                    NativeImage preview = downscaleSquare(
                            cropToSquare(NativeImage.read(input)), PREVIEW_CACHE_SIZE);
                    writeCachedPreview(cacheFile, preview, token);
                    previewTextureSize = Math.max(1, preview.getWidth());

                    registerPreview(client, preview);
                }
            } catch (Throwable t) {
                previewTextureSize = 256;
                System.err.println("[Phaze] failed to load panorama preview " + archivePath.getFileName() + ": " + t);
            }
        }

        private void registerPreview(MinecraftClient client, NativeImage image) {
            PanoramaTexture texture = PanoramaTexture.upload(previewTextureId, image);
            try {
                client.getTextureManager().registerTexture(previewTextureId, texture);
                previewTexture = texture;
            } catch (Throwable failure) {
                texture.close();
                throw failure;
            }
        }

        private void ensureFaceTexturesLoaded(MinecraftClient client) {
            if (closed || stopped || faceLoadAttempted || client == null || client.getTextureManager() == null) {
                return;
            }

            com.mojang.blaze3d.systems.RenderSystem.assertOnRenderThread();
            faceLoadAttempted = true;
            List<CompletableFuture<NativeImage>> decoded = new ArrayList<>(6);
            NativeImage[] images = new NativeImage[6];
            try {
                Throwable decodeFailure = null;
                try {
                    for (int index = 0; index < 6; index++) {
                        int face = index;
                        decoded.add(CompletableFuture.supplyAsync(() -> decodeFace(face), FACE_DECODERS));
                    }
                } catch (Throwable failure) {
                    decodeFailure = failure;
                }
                for (int index = 0; index < decoded.size(); index++) {
                    try {
                        images[index] = decoded.get(index).join();
                    } catch (CompletionException failure) {
                        if (decodeFailure == null) decodeFailure = failure.getCause();
                    }
                }
                if (decodeFailure != null) throw new CompletionException(decodeFailure);
                cubeMapTexture = new PhazeCubeMapTexture(cubeMapBase, images);
                client.getTextureManager().registerTexture(cubeMapBase, cubeMapTexture);
                facesLoaded = true;
            } catch (Throwable t) {
                if (cubeMapTexture != null) {
                    client.getTextureManager().destroyTexture(cubeMapBase);
                    cubeMapTexture.close();
                    cubeMapTexture = null;
                }
                System.err.println("[Phaze] failed to load panorama faces " + archivePath.getFileName() + ": " + t);
            } finally {
                for (NativeImage image : images) {
                    if (image != null) image.close();
                }
            }
        }

        private NativeImage decodeFace(int index) {
            try (ZipFile zip = new ZipFile(archivePath.toFile())) {
                ZipEntry entry = findEntryIgnoreCase(zip, "panorama_" + index + ".png");
                if (entry == null) throw new IOException("missing panorama_" + index + ".png");
                try (InputStream input = zip.getInputStream(entry)) {
                    return NativeImage.read(input);
                }
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
        }
    }

    private static final class RemotePanoramaDescriptor implements MenuUiSettings.PanoramaDescriptor {
        private final String id;
        private final String displayName;
        private final String archiveName;
        private final URI downloadUri;
        private final URI previewUri;
        private final Identifier previewTextureId;
        private final AtomicBoolean downloading = new AtomicBoolean(false);
        private volatile long retryPreviewAtMs;
        private boolean downloaded;
        private long downloadedCheckedMs;
        private int downloadedEpoch = -1;
        private final AtomicBoolean previewLoading = new AtomicBoolean(false);
        private final AtomicLong downloadedBytes = new AtomicLong();
        private volatile long totalBytes = -1L;
        private volatile PanoramaTexture previewTexture;
        private NativeImage pendingPreview;

        private RemotePanoramaDescriptor(String id, String displayName, String archiveName, String downloadUrl, String previewUrl) {
            this.id = id;
            this.displayName = displayName;
            this.archiveName = archiveName;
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
            long now = System.currentTimeMillis();
            if (downloadedEpoch != remoteStateEpoch || now - downloadedCheckedMs >= RESCAN_INTERVAL_MS) {
                downloadedEpoch = remoteStateEpoch;
                downloadedCheckedMs = now;
                downloaded = Files.isRegularFile(getPanoramasDirectory().resolve(archiveName));
            }
            return downloaded;
        }

        private void ensurePreview() {
            if (stopped || previewTexture != null || System.currentTimeMillis() < retryPreviewAtMs) return;
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null || !previewLoading.compareAndSet(false, true)) return;
            Path cacheFile = previewCacheFile(sanitizeTextureToken(id), 0L);
            PREVIEWS.execute(() -> {
                if (stopped) return;
                try {
                    NativeImage image = readCachedPreview(cacheFile);
                    if (image == null) {
                        HttpURLConnection connection = openDownload(previewUri);
                        try (InputStream input = connection.getInputStream()) {
                            image = downscaleSquare(cropToSquare(NativeImage.read(input)), PREVIEW_CACHE_SIZE);
                        } finally {
                            connection.disconnect();
                        }
                        writeCachedPreview(cacheFile, image, sanitizeTextureToken(id));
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
            NativeImage image = readCachedPreview(previewCacheFile(sanitizeTextureToken(id), 0L));
            if (image != null) installPreview(client, image);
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
            Path target = getPanoramasDirectory().resolve(archiveName);
            if (Files.isRegularFile(target)) {
                selectDownloaded();
                return;
            }
            if (!downloading.compareAndSet(false, true)) return;
            ensureDirectoryExists();
            downloadedBytes.set(0L);
            totalBytes = -1L;

            Path temporary = target.resolveSibling(archiveName + ".part");
            ARCHIVES.execute(() -> {
                HttpURLConnection connection = null;
                try {
                    if (stopped) return;
                    connection = openDownload(downloadUri);
                    totalBytes = connection.getContentLengthLong();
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
                    try (ZipFile ignored = new ZipFile(temporary.toFile())) {
                    }
                    Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    selectDownloaded();
                } catch (IOException | RuntimeException error) {
                    deleteCacheFile(temporary);
                    if (!stopped) System.err.println("[Phaze] remote panorama download failed: " + error);
                } finally {
                    if (connection != null) connection.disconnect();
                    downloading.set(false);
                }
            });
        }

        private void selectDownloaded() {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null) return;
            client.execute(() -> {
                if (stopped) return;
                reload();
                MenuUiSettings.getInstance().setSelectedPanoramaPreset(customIdForArchiveName(archiveName));
            });
        }
    }
}
