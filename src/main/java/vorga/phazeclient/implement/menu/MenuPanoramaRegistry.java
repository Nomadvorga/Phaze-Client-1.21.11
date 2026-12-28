package vorga.phazeclient.implement.menu;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class MenuPanoramaRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(MenuPanoramaRegistry.class);
    private static final String ROOT_DIR = "Phaze";
    private static final String PANORAMAS_DIR = "Panoramas";
    private static final long RESCAN_INTERVAL_MS = 1000L;

    private static final Map<String, CustomPanoramaDescriptor> CUSTOM_PANORAMAS = new LinkedHashMap<>();
    private static final Map<String, RemotePanoramaDescriptor> REMOTE_PANORAMAS = new LinkedHashMap<>();
    private static final PanoramaJobs PREVIEWS = new PanoramaJobs(MinecraftClient::getInstance, 2, "Phaze Panorama Preview");
    private static final PanoramaJobs ARCHIVES = new PanoramaJobs(MinecraftClient::getInstance, 1, "Phaze Panorama Archive");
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
        for (var preset : PanoramaRemoteCatalog.PRESETS) {
            REMOTE_PANORAMAS.put(preset.id(), new RemotePanoramaDescriptor(preset, PREVIEWS, ARCHIVES));
        }
    }

    public static void ensureDirectoryExists() {
        try {
            Files.createDirectories(getPanoramasDirectory());
        } catch (IOException e) {
            LOG.warn("Cannot create panoramas directory", e);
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
        if (!(preset instanceof CustomPanoramaDescriptor custom) || stopped || CUSTOM_PANORAMAS.get(custom.getId()) != custom) {
            return CompletableFuture.completedFuture(false);
        }
        return custom.prepareSelection(MinecraftClient.getInstance());
    }

    static synchronized boolean isDynamicCubeMap(Identifier cubeMapBase) {
        return findByCubeMapBase(cubeMapBase) != null;
    }

    static synchronized boolean prepareDynamicCubeMap(MinecraftClient client, Identifier cubeMapBase) {
        CustomPanoramaDescriptor descriptor = findByCubeMapBase(cubeMapBase);
        return descriptor != null && !stopped && descriptor.prepareCube(client);
    }

    private static CustomPanoramaDescriptor findByCubeMapBase(Identifier cubeMapBase) {
        if (cubeMapBase == null) {
            return null;
        }
        for (CustomPanoramaDescriptor descriptor : CUSTOM_PANORAMAS.values()) {
            if (cubeMapBase.equals(descriptor.textures.cubeBase)) {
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
        if (!stopped && remote != null) remote.activate(getPanoramasDirectory());
    }

    static void selectDownloaded(long request, Path published) {
        if (stopped) return;
        String id = PanoramaCatalog.idForArchiveName(published.getFileName().toString());
        reload().thenAccept(success -> {
            if (success && !stopped) MenuUiSettings.getInstance().completePanoramaSelection(request, CUSTOM_PANORAMAS.get(id));
        });
    }

    public static CompletableFuture<List<MenuUiSettings.PanoramaDescriptor>> importArchives(List<Path> paths) {
        List<Path> sources = new ArrayList<>(paths);
        return JOBS.submit(() -> CATALOG.importArchives(getPanoramasDirectory(), sources), result -> {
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
        return scan(true);
    }

    private static CompletableFuture<Boolean> scan(boolean urgent) {
        refresh = JOBS.submit(() -> CATALOG.scan(getPanoramasDirectory()),
                MenuPanoramaRegistry::installCatalog, ignored -> {}, urgent).completion();
        return refresh;
    }

    private static synchronized void installCatalog(List<PanoramaCatalog.Entry> entries) {
        if (stopped) return;
        MinecraftClient client = MinecraftClient.getInstance();
        Map<String, CustomPanoramaDescriptor> next = new LinkedHashMap<>();
        for (var entry : entries) {
            CustomPanoramaDescriptor existing = CUSTOM_PANORAMAS.get(entry.id());
            next.put(entry.id(), existing != null && existing.archive.equals(entry)
                    ? existing : new CustomPanoramaDescriptor(entry, JOBS));
        }
        CUSTOM_PANORAMAS.forEach((id, old) -> {
            if (next.get(id) != old) old.close(client);
        });
        CUSTOM_PANORAMAS.clear();
        CUSTOM_PANORAMAS.putAll(next);
        for (var remote : REMOTE_PANORAMAS.values()) {
            remote.updateInstalled(next.keySet());
        }
        lastRefreshCheckMs = System.currentTimeMillis();
        String selected = MenuUiSettings.getInstance().getSelectedPanoramaPresetId();
        for (var panorama : next.values()) {
            panorama.warmup(client, selected);
        }
    }

    public static synchronized CompletableFuture<Boolean> deleteCustomPanorama(String id) {
        return deleteDisplayedPanorama(id == null ? null : CUSTOM_PANORAMAS.get(id.toLowerCase(Locale.ROOT)));
    }

    static synchronized CompletableFuture<Boolean> deleteDisplayedPanorama(MenuUiSettings.PanoramaDescriptor displayed) {
        if (!(displayed instanceof CustomPanoramaDescriptor panorama) || CUSTOM_PANORAMAS.get(panorama.getId()) != panorama) {
            return CompletableFuture.completedFuture(false);
        }
        return JOBS.submit(() -> !panorama.textures.closed() && panorama.archive.deleteIfUnchanged(), deleted -> {
            if (!deleted) {
                reload();
                return false;
            }
            if (!CUSTOM_PANORAMAS.remove(panorama.getId(), panorama)) return false;
            for (var remote : REMOTE_PANORAMAS.values()) remote.updateInstalled(CUSTOM_PANORAMAS.keySet());
            panorama.close(MinecraftClient.getInstance());
            MenuUiSettings.getInstance().onPanoramaDeleted(panorama.getId());
            return true;
        }, ignored -> {}, true, false).completion();
    }

    private static synchronized void close(MinecraftClient client) {
        if (stopped) return;
        stopped = true;
        JOBS.close();
        PREVIEWS.close();
        ARCHIVES.close();
        for (CustomPanoramaDescriptor panorama : CUSTOM_PANORAMAS.values()) panorama.close(client);
        CUSTOM_PANORAMAS.clear();
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) remote.close(client);
    }

    public static synchronized List<Runnable> startupTextureTasks() {
        maybeRefresh();
        MinecraftClient client = MinecraftClient.getInstance();
        List<Runnable> tasks = new ArrayList<>();
        for (MenuUiSettings.PanoramaPreset preset : MenuUiSettings.PanoramaPreset.values()) {
            tasks.add(() -> {
                if (!stopped) preset.getRenderer().prepareTextures(client);
            });
        }
        for (CustomPanoramaDescriptor panorama : CUSTOM_PANORAMAS.values()) {
            tasks.add(() -> {
                if (!stopped && !panorama.textures.closed()) {
                    panorama.warmup(client, MenuUiSettings.getInstance().getSelectedPanoramaPresetId());
                }
            });
        }
        for (RemotePanoramaDescriptor remote : REMOTE_PANORAMAS.values()) {
            tasks.add(() -> remote.loadPreview(client, true));
        }
        return tasks;
    }

    private static synchronized void maybeRefresh() {
        long now = System.currentTimeMillis();
        if (stopped || !refresh.isDone() || now - lastRefreshCheckMs < RESCAN_INTERVAL_MS) return;
        lastRefreshCheckMs = now;
        scan(false);
    }
}
