package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static vorga.phazeclient.implement.config.JsonFiles.backup;
import static vorga.phazeclient.implement.config.ProfileStorage.validName;

public final class ConfigManager implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigManager.class);
    private final ExecutorService ownedWriter;
    private boolean closed;
    private final ProfileStorage storage;
    private final Supplier<List<Module>> moduleSupplier;
    private final Supplier<Theme> themeSupplier;
    private final MinecraftClient client;
    private final ProfileQueue actions;
    private final ProfileCatalog catalog;
    private final MenuPreferences menu;
    private final ConfigMetadata.Cache metadata = new ConfigMetadata.Cache();
    private CompletableFuture<ProfileStorage.Selection> startup;
    private CompletableFuture<Void> startupRecovery;
    private volatile CompletableFuture<Boolean> pendingSave;
    private boolean finalSaveScheduled;
    private long finalSaveRevision;
    private long revision;
    private boolean saveNextTick;
    private File currentConfig;
    private String currentConfigName = "default";
    private boolean shutdownSaved;
    private boolean activeLoaded;
    private String recoveryProfile;
    private String failedProfile;
    private String unsupportedProfile;

    private static final long AUTOSAVE_DEBOUNCE_MS = 250L;
    private volatile long dirtyAt = 0L;
    private volatile boolean autoSaveEnabled = false;
    private volatile boolean isLoadingConfig = false;

    public static ConfigManager getInstance() {
        return Main.getInstance().getConfigManager();
    }

    /** Start reading before registration. Resolve modules only when the owner applies the result. */
    public static ConfigManager open(MinecraftClient client, ModuleProvider modules, MenuPreferences menu) {
        return new ConfigManager(client.runDirectory, modules::getModules, null, menu,
                command -> client.execute(command), true, () -> modules.get(Theme.class), client);
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier) {
        this(minecraftDir, moduleSupplier, null);
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer) {
        this(minecraftDir, moduleSupplier, writer, Main.menuPreferences());
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu) {
        this(minecraftDir, moduleSupplier, writer, menu, command -> MinecraftClient.getInstance().execute(command));
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu, Executor owner) {
        this(minecraftDir, moduleSupplier, writer, menu, owner, false);
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu,
                  Executor owner, boolean prefetch) {
        this(minecraftDir, moduleSupplier, writer, menu, owner, prefetch, Theme::getInstance, null);
    }

    private ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu,
                          Executor owner, boolean prefetch, Supplier<Theme> themeSupplier, MinecraftClient client) {
        ownedWriter = writer == null ? Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("phaze-config-save").daemon().factory()) : null;
        if (writer == null) writer = ownedWriter;
        this.client = client;
        this.themeSupplier = themeSupplier;
        this.menu = menu;
        this.actions = new ProfileQueue(writer, command -> owner.execute(() -> {
            synchronized (ConfigManager.this) {
                command.run();
            }
        }));
        this.moduleSupplier = moduleSupplier;
        storage = new ProfileStorage(minecraftDir);
        catalog = new ProfileCatalog(writer, storage::listConfigNames, storage::displaySource);
        if (prefetch) {
            // Overlap file reads with module registration.
            startup = actions.submit(storage::readStartup);
        } else {
            ProfileStorage.Initial initial = storage.initialize();
            select(initial.name());
            activeLoaded = initial.vacant();
            if (activeLoaded) storage.loaded(currentConfig.toPath(), ProfileFiles.Version.EMPTY, false);
        }
    }

    private void select(String name) {
        currentConfigName = name;
        currentConfig = getConfigFile(name);
    }

    public synchronized String getCurrentConfigName() {
        return currentConfigName;
    }

    public synchronized void setCurrentConfigName(String name) {
        if (isProfileBusy() || !validName(name)) return;
        File before = currentConfig;
        finishAutoSave();
        if (!before.equals(currentConfig)) return;
        File target = getConfigFile(name);
        if (target.equals(currentConfig) && activeLoaded) return;
        if (!ProfileFiles.vacant(target.toPath())) {
            loadConfig(name);
            return;
        }
        operation(false, false, () -> {
            ProfileStorage.Selection selection = storage.readSelection(name);
            if (selection == null || !selection.files().missing()) return completedFuture(false);
            return activate(selection, null, buildCurrentConfigJson(), false);
        }).join();
    }

    public File getConfigsDir() {
        return storage.directory();
    }

    public File getConfigFile(String configName) {
        return storage.getConfigFile(configName);
    }

    public synchronized void save(File configFile) {
        if (isProfileBusy()) return;
        boolean active = configFile.toPath().toAbsolutePath().normalize()
                .equals(currentConfig.toPath().toAbsolutePath().normalize());
        finishAutoSave();
        if (active) configFile = currentConfig;
        if (!saveSnapshot(configFile, false) && configFile.equals(currentConfig) && activeLoaded) {
            dirtyAt = System.currentTimeMillis();
        }
    }

    private boolean saveSnapshot(File file, boolean updateMarker) {
        if (file.equals(currentConfig) && !activeLoaded) return false;
        try {
            boolean saved = storage.save(file, buildCurrentConfigJson(), file.equals(currentConfig), updateMarker);
            acceptConflict();
            if (saved) {
                metadata.invalidate(file.toPath());
                invalidateConfigList();
            }
            return saved;
        } catch (RuntimeException ex) {
            LOG.error("Could not serialize {}", file, ex);
            return false;
        }
    }

    private void acceptConflict() {
        String name = storage.takeConflict();
        if (name == null) return;
        failedProfile = currentConfigName;
        recoveryProfile = name;
        select(name);
        metadata.invalidate(currentConfig.toPath());
        invalidateConfigList();
    }

    public void saveConfig(String configName) {
        save(getConfigFile(configName));
    }

    public synchronized String exportCurrentToString() {
        return exportConfigToString(currentConfigName);
    }

    public synchronized boolean isProfileBusy() {
        // Between recovery attempts there is no writable old profile for activate() to save.
        // Only the recovery retry or shutdown may publish the still-live edits in that gap.
        return operationInProgress() || (!activeLoaded && startupRecovery != null);
    }

    private boolean operationInProgress() {
        return closed || startup != null || actions.busy() || isLoadingConfig || shutdownSaved;
    }

    /** Client-thread entry point. The existing writer always finishes first, with no join on a UI action. */
    private <T> CompletableFuture<T> operation(boolean background, T failure, Supplier<CompletableFuture<T>> work) {
        if (isProfileBusy()) return completedFuture(failure);
        return actions.start(background, failure, () -> {
            if (pendingSave == null) return work.get();
            File before = currentConfig;
            if (!background) {
                finishAutoSave();
                return before.equals(currentConfig) ? work.get() : completedFuture(failure);
            }
            return actions.await(pendingSave).handle((saved, error) -> !closed && finishAutoSave())
                    .thenCompose(saved -> !closed && before.equals(currentConfig) ? work.get() : completedFuture(failure));
        });
    }

    /** Preserve unsaved edits only for the active card. Never substitute it for a missing selection. */
    public synchronized String exportConfigToString(String name) {
        return export(name, false).join();
    }

    public synchronized CompletableFuture<String> exportConfigToStringAsync(String name) {
        return export(name, true);
    }

    private CompletableFuture<String> export(String name, boolean background) {
        if (!validName(name) || isProfileBusy()) return completedFuture(null);
        // Capture the exact state the user chose, including edits made while an older save was pending.
        JsonObject live;
        try {
            live = getConfigFile(name).equals(currentConfig) && activeLoaded ? buildCurrentConfigJson() : null;
        } catch (RuntimeException failure) {
            LOG.warn("Could not snapshot config {}", name, failure);
            return completedFuture(null);
        }
        return operation(background, null, () -> {
            if (live != null) return actions.io(() -> ProfileTransfer.encode(live));
            Path path = getConfigFile(name).toPath();
            return actions.io(() -> ProfileFiles.forExport(path).document()).thenCompose(document -> {
                if (document == null) return completedFuture(null);
                JsonObject portable = ConfigSnapshot.forShare(document, moduleSupplier.get(), menu, themeSupplier.get());
                return actions.io(() -> ProfileTransfer.encode(portable));
            });
        });
    }

    public String importFromString(String shareString) {
        return importFromString(shareString, null);
    }

    public synchronized String importFromString(String shareString, String preferredName) {
        return importProfile(shareString, preferredName, false).join();
    }

    public synchronized CompletableFuture<String> importFromStringAsync(String shareString, String preferredName) {
        return importProfile(shareString, preferredName, true);
    }

    private record Import(ProfileStorage.Selection selection, JsonObject document) {}

    private CompletableFuture<String> importProfile(String shareString, String preferredName, boolean background) {
        if (shareString == null) return completedFuture(null);
        long expected = revision;
        File active = currentConfig;
        return operation(background, null, () -> actions.io(() -> {
            JsonObject parsed = ProfileTransfer.decode(shareString);
            return parsed == null ? null : new Import(storage.candidate(storage.pickImportName(preferredName, active)), parsed);
        }).thenCompose(data -> {
            if (data == null || revision != expected) return completedFuture(null);
            JsonObject parsed = data.document();
            parsed.addProperty("imported", true);
            List<Module> modules = moduleSupplier.get();
            ConfigSharing.prepareImport(parsed, modules);
            Runnable apply = ConfigSnapshot.prepare(parsed.deepCopy(), modules, menu, themeSupplier.get());
            return activate(data.selection(), apply, parsed, false).thenApply(committed -> {
                if (!committed) return null;
                // Preserve local account fields until the first normal save of the sanitized share.
                markDirty();
                return data.selection().name();
            });
        }));
    }

    private JsonObject buildCurrentConfigJson() {
        JsonObject config = new JsonObject();
        SettingSerializer.markCurrent(config);
        JsonObject modules = new JsonObject();

        for (Module module : moduleSupplier.get()) {
            JsonObject moduleData = new JsonObject();
            moduleData.addProperty("enabled", module.isState());
            moduleData.addProperty("key", module.getKey());

            if (module instanceof RectHudModule hud) HudConfig.write(hud, moduleData);
            JsonObject settings = new JsonObject();
            SettingSerializer.write(module, settings);
            moduleData.add("settings", settings);
            modules.add(module.getName(), moduleData);
        }

        config.add("modules", modules);
        Theme theme = themeSupplier.get();
        config.addProperty("theme", theme.menuTheme.getSerializedSelection());
        config.addProperty("blurRadius", theme.blurRadius.getSerializedValue());
        config.addProperty("menuPanoramaSpeed", menu.getPanoramaSpeed());
        config.addProperty("menuGuiFpsLimit", menu.getGuiFpsLimit());
        config.addProperty("menuGuiScale", theme.guiScale.getSerializedValue());
        config.addProperty("menuPanoramaPreset", menu.getSelectedPanoramaPresetId());
        config.addProperty("customMainMenuEnabled", menu.isCustomMainMenuEnabled());
        config.addProperty("menuPanoramaSpeedScaleVersion", MenuPreferences.PANORAMA_SPEED_SCALE_VERSION);
        writeScreenReference(config);
        return config;
    }

    public synchronized void saveCurrentConfig() {
        if (operationInProgress()) return;
        saveCurrentConfigInternal();
    }

    private boolean saveCurrentConfigInternal() {
        finishAutoSave();
        if (!activeLoaded && startupRecovery != null) {
            // Last chance after a failed recovery job, including rejection by a closing executor.
            return installRecovery(storage.createRecovery(currentConfig, buildCurrentConfigJson()), revision);
        }
        if (activeLoaded) {
            saveNextTick = false;
            if (saveSnapshot(currentConfig, true)) {
                dirtyAt = 0L;
                return true;
            }
            dirtyAt = System.currentTimeMillis();
        }
        return false;
    }

    /** Capture on the owner. File publication can run while the remaining shutdown steps execute. */
    public synchronized void beginShutdown() {
        if (closed || shutdownSaved || finalSaveScheduled || isLoadingConfig || startup != null) return;
        invalidateConfigList(); // Let the writer skip any remaining card metadata before the final save.
        // A recovery only selects a new destination. It cannot reactivate modules after cleanup.
        if (startupRecovery != null && !startupRecovery.isDone()) {
            actions.stopAccepting();
            return;
        }
        actions.drain();
        if (!activeLoaded) return;
        finalSaveRevision = revision;
        finalSaveScheduled = queueSnapshot();
    }

    /** Durability barrier. Synchronous fallback also supports callers that skip beginShutdown(). */
    public synchronized void saveOnShutdown() {
        if (closed || shutdownSaved || isLoadingConfig || startup != null) return;
        invalidateConfigList();
        actions.drain();
        boolean published = finalSaveScheduled && finishAutoSave() && revision == finalSaveRevision;
        finalSaveScheduled = false;
        if (published || saveCurrentConfigInternal()) {
            shutdownSaved = true;
            autoSaveEnabled = false;
            saveNextTick = false;
            dirtyAt = 0L;
        }
    }

    /** Startup rollback and post-save teardown. Never take another snapshot or run a pending UI apply. */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            autoSaveEnabled = false;
            invalidateConfigList();
            actions.close();
            pendingSave = null;
            startup = null;
        }
        // Never wait for the writer while holding the monitor needed by an owner callback.
        if (ownedWriter != null) ownedWriter.close();
    }

    public void finishPendingOnExit() {
        actions.finishPendingOnExit(pendingSave);
    }

    public synchronized void enableAutoSave() {
        if (!closed && !shutdownSaved) autoSaveEnabled = true;
    }

    public synchronized void markDirty() {
        if (closed) return;
        if (!isLoadingConfig) revision++;
        if (autoSaveEnabled && !isLoadingConfig) {
            dirtyAt = System.currentTimeMillis();
        }
    }

    /** Module toggles and key changes skip the slider debounce and share one end-of-tick snapshot. */
    public synchronized void requestAutoSave() {
        if (closed) return;
        if (!isLoadingConfig) revision++;
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) return;
        saveNextTick = true;
        dirtyAt = System.currentTimeMillis();
    }

    public synchronized void flushIfDirty() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved || actions.busy()) return;
        if (!activeLoaded) {
            if (startupRecovery != null && System.currentTimeMillis() - dirtyAt >= AUTOSAVE_DEBOUNCE_MS) recoverStartup(true);
            return;
        }
        if (pendingSave != null && !pendingSave.isDone()) return;
        finishAutoSave();
        if (dirtyAt == 0L || (!saveNextTick && System.currentTimeMillis() - dirtyAt < AUTOSAVE_DEBOUNCE_MS)) return;
        saveNextTick = false;
        dirtyAt = 0L;
        queueSnapshot();
    }

    private boolean queueSnapshot() {
        try {
            JsonObject snapshot = buildCurrentConfigJson();
            File file = currentConfig;
            pendingSave = actions.publishAfter(pendingSave, () -> storage.save(file, snapshot, true, true));
            return true;
        } catch (RuntimeException ex) {
            dirtyAt = System.currentTimeMillis();
            LOG.error("Could not schedule save of {}", currentConfig, ex);
            return false;
        }
    }

    /** Ordinary ticks coalesce edits. Only the final shutdown snapshot may wait behind another write. */
    private boolean finishAutoSave() {
        if (pendingSave == null) return true;
        try {
            boolean saved = pendingSave.join();
            acceptConflict();
            if (saved) {
                metadata.invalidate(currentConfig.toPath());
                invalidateConfigList();
                return true;
            }
        } catch (CompletionException ex) {
            LOG.error("Background save failed for {}", currentConfig, ex.getCause());
        } finally {
            pendingSave = null;
        }
        if (dirtyAt == 0L) dirtyAt = System.currentTimeMillis();
        return false;
    }

    public synchronized void flushNow() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) {
            return;
        }
        saveCurrentConfig();
    }

    public synchronized boolean loadConfig(String name) {
        return load(name, false).join();
    }

    public synchronized CompletableFuture<Boolean> loadConfigAsync(String name) {
        return load(name, true);
    }

    private CompletableFuture<Boolean> load(String name, boolean background) {
        if (!validName(name) || isProfileBusy()) return completedFuture(false);
        // Re-selecting a dirty card must not discard an edit, even while a save is queued.
        if (activeLoaded && (dirtyAt != 0L || pendingSave != null) && getConfigFile(name).equals(currentConfig)) {
            return completedFuture(true);
        }
        long expected = revision;
        File before = currentConfig;
        return operation(background, false, () -> reloadFromDisk(name, expected)).thenApply(loaded -> {
            if (!loaded && expected == revision && before.equals(currentConfig)) failedProfile = name;
            return loaded;
        });
    }

    private CompletableFuture<Boolean> reloadFromDisk(String name, long expected) {
        return actions.io(() -> storage.readSelection(name)).thenCompose(selection ->
                expected == revision && selection != null ? applyFromDisk(selection) : completedFuture(false));
    }

    private CompletableFuture<Boolean> applyFromDisk(ProfileStorage.Selection selection) {
        LoadedProfile profile = prepareLoad(selection.name(), selection.files());
        if (profile == null) return completedFuture(false);
        return activate(selection, profile.apply, null, profile.recovered);
    }

    private record LoadedProfile(Runnable apply, boolean recovered) {}

    private LoadedProfile prepareLoad(String name, ProfileFiles files) {
        Path path = getConfigFile(name).toPath();
        if (name.equals(unsupportedProfile)) unsupportedProfile = null;
        if (files.protectedFile()) {
            if (files.unsupported()) unsupportedProfile = name;
            return null;
        }
        if (name.equals("default") && files.missing()) {
            JsonObject defaults = new JsonObject();
            defaults.add("modules", new JsonObject());
            return new LoadedProfile(ConfigSnapshot.prepare(defaults, moduleSupplier.get(), menu, themeSupplier.get()), false);
        }
        Runnable prepared = prepareSnapshot(path, files.primary().document());
        if (prepared != null) return new LoadedProfile(prepared, false);
        Runnable fallback = prepareSnapshot(backup(path), files.backup().document());
        if (fallback != null) {
            LOG.warn("Restoring {} from its backup", path);
            return new LoadedProfile(fallback, true);
        }
        LOG.warn("No readable config or backup for {}", path);
        return null;
    }

    private Runnable prepareSnapshot(Path path, JsonObject config) {
        if (config == null) return null;
        try {
            return ConfigSnapshot.prepare(config, moduleSupplier.get(), menu, themeSupplier.get());
        } catch (RuntimeException ex) {
            LOG.warn("Invalid config {}", path, ex);
            return null;
        }
    }

    private CompletableFuture<Boolean> activate(ProfileStorage.Selection selection, Runnable prepared,
                                                JsonObject newFile, boolean recovered) {
        String name = selection.name();
        File target = getConfigFile(name);
        long expected = revision;
        JsonObject previous = prepared == null ? newFile.deepCopy() : buildCurrentConfigJson();
        ProfileStorage.Activation disk = new ProfileStorage.Activation(storage, target, currentConfig,
                !target.equals(currentConfig) && activeLoaded, selection, previous, newFile);
        return actions.io(disk::publish).thenCompose(published -> {
            acceptConflict();
            if (disk.writeOld()) metadata.invalidate(disk.oldFile().toPath());
            if (newFile != null) metadata.invalidate(target.toPath());
            invalidateConfigList();
            if (!published) {
                if (disk.writeOld()) dirtyAt = System.currentTimeMillis();
                return completedFuture(false);
            }
            // Changes made while saving the old profile stay live and are picked up by autosave.
            if (expected != revision) return actions.io(disk::undoPublication);
            isLoadingConfig = true;
            try {
                // Creating a copy must not reset transient state or re-activate any modules.
                if (prepared != null) applyWithRollback(prepared, previous, newFile != null);
                select(name);
                activeLoaded = true;
                if (disk.switching()) storage.switched();
                if (newFile == null) storage.loaded(target.toPath(), selection.files().version(), recovered);
                if (name.equals(failedProfile)) failedProfile = null;
                saveNextTick = false;
                dirtyAt = 0L;
                return completedFuture(true);
            } catch (RuntimeException failure) {
                LOG.error("Could not activate config {}", name, failure);
                return actions.io(disk::undoPublication);
            } finally {
                isLoadingConfig = false;
            }
        });
    }

    private void applyWithRollback(Runnable prepared, JsonObject previous, boolean importing) {
        ConfigEffects.apply(() -> {
            try {
                resetDefaults(importing);
                prepared.run();
            } catch (RuntimeException failure) {
                try {
                    applyConfigJson(previous);
                } catch (RuntimeException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        });
    }

    private void applyConfigJson(JsonObject config) {
        ConfigSnapshot.prepare(config, moduleSupplier.get(), menu, themeSupplier.get()).run();
    }

    private void applyInCodeDefaults() {
        resetDefaults(false);
    }

    private void resetDefaults(boolean importing) {
        for (Module module : moduleSupplier.get()) {
            module.setKey(0);
            for (Setting setting : module.settings()) {
                if (!importing || !ConfigSharing.keepOnImport(module, setting.getConfigId())) setting.reset();
            }
            if (module instanceof RectHudModule hud) hud.resetHudTransform();
        }
        Theme theme = themeSupplier.get();
        theme.menuTheme.setSelected("Blue");
        theme.blurRadius.setValue(5.0F);
        menu.resetToDefaults();
    }

    private void writeScreenReference(JsonObject config) {
        if (client == null || client.getWindow() == null) {
            return;
        }
        int width = client.getWindow().getScaledWidth();
        int height = client.getWindow().getScaledHeight();
        if (width > 0 && height > 0) {
            config.addProperty("screen_w", width);
            config.addProperty("screen_h", height);
        }
    }

    public synchronized void loadCurrentConfig() {
        if (closed) return;
        boolean loaded;
        boolean prefetched = startup != null;
        if (prefetched) {
            // Apply only after registration, before services read their enabled state.
            ProfileStorage.Selection initial;
            try {
                initial = startup.join();
            } catch (CompletionException failure) {
                LOG.error("Could not initialize profiles", failure.getCause());
                initial = null;
            }
            startup = null;
            if (initial == null) {
                // The selection is unknown. Keep live edits in a detached recovery without touching its marker.
                select("default");
                recoverStartup(true);
                return;
            }
            select(initial.name());
            ProfileStorage.Selection selection = initial;
            loaded = operation(false, false, () -> applyFromDisk(selection)).join();
        } else {
            if (isProfileBusy()) return;
            loaded = operation(false, false, () -> reloadFromDisk(currentConfigName, revision)).join();
        }
        if (!loaded && !activeLoaded) recoverStartup(prefetched);
    }

    private void recoverStartup(boolean background) {
        // Until publication succeeds neither generation of the failed profile is a save target.
        failedProfile = currentConfigName;
        File source = currentConfig;
        long expected = revision;
        // No active profile or pending autosave exists yet. Keep ordinary operations locked out on retry.
        startupRecovery = actions.start(background, false, () -> {
            JsonObject snapshot = buildCurrentConfigJson();
            return actions.io(() -> storage.createRecovery(source, snapshot))
                    .thenApply(result -> installRecovery(result, expected));
        }).thenAccept(saved -> {
            if (!saved) dirtyAt = System.currentTimeMillis();
        });
    }

    private boolean installRecovery(ProfileStorage.Recovery result, long expected) {
        if (result == null) return false;
        select(result.name());
        recoveryProfile = result.name();
        activeLoaded = true;
        metadata.invalidate(currentConfig.toPath());
        invalidateConfigList();
        if (revision == expected && result.markerSaved()) {
            dirtyAt = 0L;
            saveNextTick = false;
        } else if (dirtyAt == 0L) {
            dirtyAt = System.currentTimeMillis();
        }
        LOG.warn("Could not open {} at startup. Further changes will be saved to {}", failedProfile, recoveryProfile);
        return result.markerSaved();
    }

    public synchronized String getFailedProfile() {
        return failedProfile;
    }

    public synchronized String getUnsupportedProfile() {
        return unsupportedProfile;
    }

    public synchronized String getRecoveryProfile() {
        return recoveryProfile;
    }

    public synchronized ProfileCatalog.Snapshot catalog() {
        return catalog.current(!isProfileBusy());
    }

    public boolean isConfigNameCached(String name) {
        return catalog.current(false).names().stream().anyMatch(name::equalsIgnoreCase);
    }

    /** Synchronous compatibility API. Rendering and hit testing use catalog() instead. */
    public String[] getConfigList() {
        return storage.listConfigNames();
    }

    private void invalidateConfigList() {
        catalog.invalidate();
    }

    public synchronized boolean configExists(String configName) {
        return Files.isRegularFile(storage.displaySource(configName));
    }

    public synchronized ConfigMetadata metadata(String configName) {
        return metadata.read(storage.displaySource(configName));
    }

    public boolean isImportedConfig(String configName) {
        return metadata(configName).imported();
    }

    public synchronized void deleteConfig(String name) {
        delete(name, false).join();
    }

    public synchronized CompletableFuture<Boolean> deleteConfigAsync(String name) {
        return delete(name, true);
    }

    private CompletableFuture<Boolean> delete(String name, boolean background) {
        if (!validName(name)) return completedFuture(false);
        File file = getConfigFile(name);
        long expected = revision;
        return operation(background, false, () -> {
            CompletableFuture<Boolean> switched;
            if (!file.equals(currentConfig)) {
                switched = completedFuture(true);
            } else if (!file.equals(getConfigFile("default"))) {
                switched = reloadFromDisk("default", expected);
            } else {
                switched = actions.io(() -> Arrays.stream(storage.listConfigNames())
                                .filter(n -> !n.equalsIgnoreCase("default")).findFirst().orElse(null))
                        .thenCompose(fallback -> fallback == null ? completedFuture(revision == expected)
                                : reloadFromDisk(fallback, expected));
            }
            return switched.thenCompose(ok -> {
                if (!ok) return completedFuture(false);
                String activeName = currentConfigName;
                return actions.io(() -> storage.deleteProfile(file.toPath(), activeName)).thenApply(deleted -> {
                    invalidateConfigList();
                    if (!deleted) return false;
                    metadata.invalidate(file.toPath());
                    if (name.equals(failedProfile)) failedProfile = null;
                    if (name.equals(unsupportedProfile)) unsupportedProfile = null;
                    if (name.equals(recoveryProfile)) recoveryProfile = null;
                    if (file.equals(currentConfig) && expected == revision) {
                        // The only remaining card is the virtual default. Preserve edits made during deletion.
                        isLoadingConfig = true;
                        try {
                            JsonObject defaults = new JsonObject();
                            defaults.add("modules", new JsonObject());
                            applyWithRollback(ConfigSnapshot.prepare(defaults, moduleSupplier.get(), menu, themeSupplier.get()),
                                    buildCurrentConfigJson(), false);
                            saveNextTick = false;
                            dirtyAt = 0;
                        } finally {
                            isLoadingConfig = false;
                        }
                    }
                    return true;
                });
            });
        });
    }

    public synchronized boolean renameConfig(String oldName, String newName) {
        return rename(oldName, newName, false).join();
    }

    public synchronized CompletableFuture<Boolean> renameConfigAsync(String oldName, String newName) {
        return rename(oldName, newName, true);
    }

    private CompletableFuture<Boolean> rename(String oldName, String newName, boolean background) {
        if (!validName(oldName) || !validName(newName)) return completedFuture(false);
        File active = currentConfig;
        File file = getConfigFile(oldName);
        Path from = file.toPath();
        Path to = getConfigFile(newName).toPath();
        boolean renamingActive = file.equals(active);
        return operation(background, false, () -> actions.io(() -> storage.nameAvailable(newName, active)
                && storage.moveProfile(from, to, renamingActive, newName)).thenApply(moved -> {
            invalidateConfigList();
            if (!moved) return false;
            if (renamingActive) select(newName);
            if (oldName.equals(failedProfile)) failedProfile = newName;
            if (oldName.equals(unsupportedProfile)) unsupportedProfile = newName;
            if (oldName.equals(recoveryProfile)) recoveryProfile = newName;
            metadata.invalidate(from);
            metadata.invalidate(to);
            return true;
        }));
    }

    public synchronized String createNewConfig() {
        return create(false).join();
    }

    public synchronized CompletableFuture<String> createNewConfigAsync() {
        return create(true);
    }

    private CompletableFuture<String> create(boolean background) {
        File active = currentConfig;
        long expected = revision;
        return operation(background, null, () -> actions.io(() -> storage.candidate(storage.nextNewConfigName("new-config", active)))
                .thenCompose(selection -> {
                    if (selection == null || revision != expected) return completedFuture(null);
                    return activate(selection, null, buildCurrentConfigJson(), false).thenApply(ok -> ok ? selection.name() : null);
                }));
    }
}
