package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static vorga.phazeclient.implement.config.JsonFiles.backup;

public final class ConfigManager {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigManager.class);
    private static final Executor AUTOSAVE_WRITER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("phaze-config-save").daemon().factory());
    private static final class Holder {
        private static final ConfigManager INSTANCE = new ConfigManager();
    }

    private final File configsDir;
    private final File currentConfigFile;
    private final Supplier<List<Module>> moduleSupplier;
    private final ProfileQueue actions;
    private final ProfileCatalog catalog;
    private final MenuPreferences menu;
    private final ConfigMetadata.Cache metadata = new ConfigMetadata.Cache();
    private volatile CompletableFuture<Boolean> pendingSave;
    private long revision;
    private boolean saveNextTick;
    private File currentConfig;
    private String currentConfigName = "default";
    private boolean shutdownSaved;
    private boolean activeLoaded;
    private boolean recoveredFromBackup;
    private String recoveryProfile;
    private String failedProfile;
    private String unsupportedProfile;

    private static final long AUTOSAVE_DEBOUNCE_MS = 250L;
    private volatile long dirtyAt = 0L;
    private volatile boolean autoSaveEnabled = false;
    private volatile boolean isLoadingConfig = false;

    public static ConfigManager getInstance() {
        return Holder.INSTANCE;
    }

    private ConfigManager() {
        this(MinecraftClient.getInstance().runDirectory,
                () -> Main.getInstance().getModuleProvider().getModules());
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier) {
        this(minecraftDir, moduleSupplier, AUTOSAVE_WRITER);
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer) {
        this(minecraftDir, moduleSupplier, writer, Main.menuPreferences());
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu) {
        this(minecraftDir, moduleSupplier, writer, menu, command -> MinecraftClient.getInstance().execute(command));
    }

    ConfigManager(File minecraftDir, Supplier<List<Module>> moduleSupplier, Executor writer, MenuPreferences menu, Executor owner) {
        this.menu = menu;
        this.actions = new ProfileQueue(writer, command -> owner.execute(() -> {
            synchronized (ConfigManager.this) {
                command.run();
            }
        }));
        this.moduleSupplier = moduleSupplier;
        File configDir = new File(minecraftDir, "Phaze");
        configsDir = new File(configDir, "configs");
        catalog = new ProfileCatalog(writer, this::listConfigNames, name -> ProfileFiles.displaySource(getConfigFile(name).toPath()));
        File filesDir = new File(configDir, "files");
        currentConfigFile = new File(filesDir, "current_config.json");

        try {
            Files.createDirectories(configsDir.toPath());
            Files.createDirectories(filesDir.toPath());
        } catch (IOException ex) {
            LOG.error("Could not initialize {}", configDir, ex);
        }
        Path marker = currentConfigFile.toPath();
        String name = readActiveName(marker);
        if (name == null) name = readActiveName(backup(marker));
        select(name != null ? name : "default");
        // Never publish defaults over a profile that has not been loaded successfully yet.
        activeLoaded = ProfileFiles.vacant(currentConfig.toPath());
    }

    private static boolean validName(String name) {
        return name != null && !name.isBlank()
                && name.chars().noneMatch(c -> c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0);
    }

    private static String readActiveName(Path path) {
        JsonObject json = JsonFiles.read(path);
        if (json == null) return null;
        var value = json.get("current_config");
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                && validName(value.getAsString())) return value.getAsString();
        LOG.warn("Invalid active config name in {}", path);
        return null;
    }

    private boolean saveActiveName(String name) {
        return saveActiveName(currentConfigFile.toPath(), name);
    }

    private static boolean saveActiveName(Path marker, String name) {
        String previous = readActiveName(marker);
        if (name.equals(previous)) return true;
        return writeActiveName(marker, name, previous != null);
    }

    private static boolean writeActiveName(Path marker, String name, boolean rotateBackup) {
        JsonObject json = new JsonObject();
        json.addProperty("current_config", name);
        return JsonFiles.write(marker, json, rotateBackup);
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
        finishAutoSave();
        File target = getConfigFile(name);
        if (target.equals(currentConfig) && activeLoaded) {
            if (saveActiveName(name)) select(name);
            return;
        }
        if (!ProfileFiles.vacant(target.toPath())) {
            loadConfig(name);
            return;
        }
        if (saveActiveName(name)) {
            select(name);
            activeLoaded = true;
            recoveredFromBackup = false;
        }
    }

    public File getConfigsDir() {
        return configsDir;
    }

    public File getConfigFile(String configName) {
        if (!validName(configName)) throw new IllegalArgumentException("Invalid config name");
        return new File(configsDir, configName + ".Phaze");
    }

    public synchronized void save(File configFile) {
        if (isProfileBusy()) return;
        finishAutoSave();
        saveSnapshot(configFile);
    }

    private boolean saveSnapshot(File file) {
        if (file.equals(currentConfig) && !activeLoaded) return false;
        try {
            return writeSnapshot(file, buildCurrentConfigJson());
        } catch (RuntimeException ex) {
            LOG.error("Could not serialize {}", file, ex);
            return false;
        }
    }

    private boolean writeSnapshot(File file, JsonObject snapshot) {
        boolean recovered = file.equals(currentConfig) && recoveredFromBackup;
        if (!publishSnapshot(file.toPath(), snapshot, recovered)) return false;
        if (file.equals(currentConfig)) recoveredFromBackup = false;
        metadata.invalidate(file.toPath());
        invalidateConfigList();
        return true;
    }

    // No manager lock or Minecraft state on the writer thread. Explicit profile actions can safely join it.
    private static boolean publishSnapshot(Path path, JsonObject snapshot, boolean recovered) {
        // Recheck on the writer as the files may have been replaced since the last load.
        ProfileFiles files = ProfileFiles.read(path);
        if (files.protectedFile() || (files.missing() && !Files.notExists(JsonFiles.temporary(path)))) return false;
        JsonObject existing = recovered ? null : files.primary().document();
        JsonObject markerSource = existing != null ? existing : files.backup().document();
        if (isImported(markerSource)) snapshot.addProperty("imported", true);
        return JsonFiles.writeProfile(path, snapshot, existing != null);
    }

    public void saveConfig(String configName) {
        save(getConfigFile(configName));
    }

    public synchronized String exportCurrentToString() {
        return exportConfigToString(currentConfigName);
    }

    public synchronized boolean isProfileBusy() {
        return actions.busy() || isLoadingConfig || shutdownSaved;
    }

    /** Client-thread entry point. The existing writer always finishes first, with no join on a UI action. */
    private <T> CompletableFuture<T> operation(boolean background, T failure, Supplier<CompletableFuture<T>> work) {
        if (isProfileBusy()) return completedFuture(failure);
        return actions.start(background, failure, () -> {
            if (pendingSave == null) return work.get();
            if (!background) {
                finishAutoSave();
                return work.get();
            }
            return actions.await(pendingSave).handle((saved, error) -> finishAutoSave())
                    .thenCompose(saved -> work.get());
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
            return actions.io(() -> JsonFiles.inspectProfile(ProfileFiles.displaySource(path)).document()).thenCompose(document -> {
                if (document == null || prepareSnapshot(path, document.deepCopy()) == null) return completedFuture(null);
                return actions.io(() -> ProfileTransfer.encode(document));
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

    private record Import(String name, JsonObject document) {}

    private CompletableFuture<String> importProfile(String shareString, String preferredName, boolean background) {
        if (shareString == null) return completedFuture(null);
        long expected = revision;
        File active = currentConfig;
        return operation(background, null, () -> actions.io(() -> {
            JsonObject parsed = ProfileTransfer.decode(shareString);
            return parsed == null ? null : new Import(pickImportName(preferredName, active), parsed);
        }).thenCompose(data -> {
            if (data == null || revision != expected) return completedFuture(null);
            JsonObject parsed = data.document();
            parsed.addProperty("imported", true);
            List<Module> modules = moduleSupplier.get();
            ConfigSharing.prepareImport(parsed, modules);
            Runnable apply = ConfigSnapshot.prepare(parsed.deepCopy(), modules, menu);
            return activate(data.name(), apply, parsed, false).thenApply(committed -> {
                if (!committed) return null;
                // Preserve local account fields until the first normal save of the sanitized share.
                markDirty();
                return data.name();
            });
        }));
    }

    private boolean nameAvailable(String name, File active) {
        File file = getConfigFile(name);
        return !file.equals(active) && ProfileFiles.vacant(file.toPath());
    }

    private String pickImportName(String preferredName, File active) {
        if (preferredName != null) {
            String sanitised = preferredName.trim();
            if (!sanitised.isEmpty()
                    && sanitised.matches("[A-Za-z0-9_\\-]{1,32}")
                    && nameAvailable(sanitised, active)) {
                return sanitised;
            }
            if (sanitised.matches("[A-Za-z0-9_\\-]{1,30}")) {
                for (int i = 2; i < 1000; i++) {
                    String candidate = sanitised + "_" + i;
                    if (nameAvailable(candidate, active)) {
                        return candidate;
                    }
                }
            }
        }
        return nextImportedName(active);
    }

    private String nextImportedName(File active) {
        for (int i = 1; i < 1000; i++) {
            String candidate = i == 1 ? "imported" : "imported_" + i;
            if (nameAvailable(candidate, active)) {
                return candidate;
            }
        }
        return "imported_" + System.currentTimeMillis();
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
        Theme theme = Theme.getInstance();
        config.addProperty("theme", theme.menuTheme.getSerializedSelection());
        config.addProperty("blurRadius", theme.blurRadius.getValue());
        config.addProperty("menuPanoramaSpeed", menu.getPanoramaSpeed());
        config.addProperty("menuGuiFpsLimit", menu.getGuiFpsLimit());
        config.addProperty("menuGuiScale", menu.getGuiScale());
        config.addProperty("menuPanoramaPreset", menu.getSelectedPanoramaPresetId());
        config.addProperty("customMainMenuEnabled", menu.isCustomMainMenuEnabled());
        config.addProperty("menuPanoramaSpeedScaleVersion", MenuPreferences.PANORAMA_SPEED_SCALE_VERSION);
        writeScreenReference(config);
        return config;
    }

    public synchronized void saveCurrentConfig() {
        if (isProfileBusy()) {
            return;
        }
        saveCurrentConfigInternal();
    }

    private boolean saveCurrentConfigInternal() {
        finishAutoSave();
        if (activeLoaded) {
            saveNextTick = false;
            if (saveSnapshot(currentConfig) && saveActiveName(currentConfigName)) {
                dirtyAt = 0L;
                return true;
            }
            dirtyAt = System.currentTimeMillis();
        }
        return false;
    }

    public synchronized void saveOnShutdown() {
        if (shutdownSaved || isLoadingConfig) return;
        actions.drain();
        if (saveCurrentConfigInternal()) {
            shutdownSaved = true;
            autoSaveEnabled = false;
        }
    }

    public void finishPendingOnExit() {
        actions.finishPendingOnExit(pendingSave);
    }

    public synchronized void enableAutoSave() {
        if (!shutdownSaved) autoSaveEnabled = true;
    }

    public synchronized void markDirty() {
        if (!isLoadingConfig) revision++;
        if (autoSaveEnabled && !isLoadingConfig) {
            dirtyAt = System.currentTimeMillis();
        }
    }

    /** Module toggles and key changes skip the slider debounce and share one end-of-tick snapshot. */
    public synchronized void requestAutoSave() {
        if (!isLoadingConfig) revision++;
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) return;
        saveNextTick = true;
        dirtyAt = System.currentTimeMillis();
    }

    public synchronized void flushIfDirty() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved || !activeLoaded || actions.busy()) return;
        if (pendingSave != null && !pendingSave.isDone()) return;
        finishAutoSave();
        if (dirtyAt == 0L || (!saveNextTick && System.currentTimeMillis() - dirtyAt < AUTOSAVE_DEBOUNCE_MS)) return;
        saveNextTick = false;
        dirtyAt = 0L;
        try {
            JsonObject snapshot = buildCurrentConfigJson();
            Path path = currentConfig.toPath();
            Path marker = currentConfigFile.toPath();
            String name = currentConfigName;
            boolean recovered = recoveredFromBackup;
            pendingSave = actions.submit(() -> publishSnapshot(path, snapshot, recovered)
                    && saveActiveName(marker, name));
        } catch (RuntimeException ex) {
            dirtyAt = System.currentTimeMillis();
            LOG.error("Could not schedule save of {}", currentConfig, ex);
        }
    }

    /** At most one snapshot is in flight. Newer edits remain dirty until the next tick or explicit save. */
    private boolean finishAutoSave() {
        if (pendingSave == null) return true;
        try {
            if (pendingSave.join()) {
                recoveredFromBackup = false;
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
        return operation(background, false, () -> reloadFromDisk(name, expected)).thenApply(loaded -> {
            if (!loaded && expected == revision) failedProfile = name;
            return loaded;
        });
    }

    private CompletableFuture<Boolean> reloadFromDisk(String name, long expected) {
        Path path = getConfigFile(name).toPath();
        return actions.io(() -> ProfileFiles.forLoad(path)).thenCompose(files -> {
            if (expected != revision) return completedFuture(false);
            LoadedProfile profile = prepareLoad(name, files);
            if (profile == null) return completedFuture(false);
            return activate(name, profile.apply, null, profile.recovered);
        });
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
            return new LoadedProfile(ConfigSnapshot.prepare(defaults, moduleSupplier.get(), menu), false);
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
            return ConfigSnapshot.prepare(config, moduleSupplier.get(), menu);
        } catch (RuntimeException ex) {
            LOG.warn("Invalid config {}", path, ex);
            return null;
        }
    }

    /** All values crossing to the writer are immutable paths, flags or detached documents. */
    private record Activation(String name, File target, String oldName, File oldFile, Path marker,
                              boolean writeOld, boolean recoveredOld, JsonObject previous, JsonObject creating) {
        boolean switching() {
            return !target.equals(oldFile);
        }

        boolean publish() {
            if (writeOld && !publishSnapshot(oldFile.toPath(), previous, recoveredOld)) return false;
            if (creating != null) {
                Path path = target.toPath();
                if (!ProfileFiles.vacant(path) || !JsonFiles.writeProfile(path, creating, false)) {
                    return false;
                }
            }
            if (!switching() || saveActiveName(marker, name)) return true;
            if (creating != null) deleteFiles(target.toPath());
            return false;
        }

        boolean undoPublication() {
            if (switching() && !saveActiveName(marker, oldName)) LOG.error("Could not restore active profile metadata");
            if (creating != null) deleteFiles(target.toPath());
            return false;
        }
    }

    private CompletableFuture<Boolean> activate(String name, Runnable prepared, JsonObject newFile, boolean recovered) {
        File target = getConfigFile(name);
        long expected = revision;
        JsonObject previous = prepared == null ? newFile.deepCopy() : buildCurrentConfigJson();
        Activation disk = new Activation(name, target, currentConfigName, currentConfig, currentConfigFile.toPath(),
                !target.equals(currentConfig) && activeLoaded, recoveredFromBackup, previous, newFile);
        return actions.io(disk::publish).thenCompose(published -> {
            if (disk.writeOld) metadata.invalidate(disk.oldFile.toPath());
            if (newFile != null) metadata.invalidate(target.toPath());
            invalidateConfigList();
            if (!published) {
                if (disk.writeOld) dirtyAt = System.currentTimeMillis();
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
                recoveredFromBackup = recovered;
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
        ConfigSnapshot.prepare(config, moduleSupplier.get(), menu).run();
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
        Theme.getInstance().menuTheme.setSelected("Blue");
        Theme.getInstance().blurRadius.setValue(5.0F);
        menu.resetToDefaults();
    }

    private static void writeScreenReference(JsonObject config) {
        MinecraftClient client = MinecraftClient.getInstance();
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
        if (isProfileBusy()) return;
        if (operation(false, false, () -> reloadFromDisk(currentConfigName, revision)).join() || activeLoaded) return;
        // Initial load failed for both copies. Keep both untouched, including on the next shutdown.
        failedProfile = currentConfigName;
        String replacement = nextNewConfigName("recovered-", currentConfig);
        if (replacement == null) return;
        select(replacement);
        recoveryProfile = replacement;
        activeLoaded = true;
        recoveredFromBackup = false;
        if (saveCurrentConfigInternal()) {
            LOG.warn("Could not open {} at startup. Further changes will be saved to {}", failedProfile, replacement);
        } else {
            LOG.error("Could not create recovery profile {}. Autosave will retry", replacement);
        }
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
        return listConfigNames();
    }

    private void invalidateConfigList() {
        catalog.invalidate();
    }

    private String[] listConfigNames() {
        File[] files = configsDir.listFiles((dir, name) -> name.endsWith(".Phaze")
                || name.endsWith(".Phaze.bak") || name.endsWith(".Phaze.tmp"));

        Set<String> uniqueNames = new LinkedHashSet<>();
        uniqueNames.add("default");
        if (files != null) {
            for (File file : files) {
                String name = file.getName().substring(0, file.getName().lastIndexOf(".Phaze"));
                if (validName(name) && file.isFile()) uniqueNames.add(name);
            }
        }

        String[] configs = uniqueNames.toArray(new String[0]);
        Arrays.sort(configs, CONFIG_LIST_ORDER);
        return configs;
    }

    private static final Comparator<String> CONFIG_LIST_ORDER = (a, b) -> {
        int aRank = pinnedRank(a);
        int bRank = pinnedRank(b);
        if (aRank != bRank) return Integer.compare(aRank, bRank);
        return a.compareToIgnoreCase(b);
    };

    private static int pinnedRank(String name) {
        if ("default".equalsIgnoreCase(name)) return 0;
        if ("autosave".equalsIgnoreCase(name)) return 1;
        return 2;
    }

    public synchronized boolean configExists(String configName) {
        return Files.isRegularFile(ProfileFiles.displaySource(getConfigFile(configName).toPath()));
    }

    private static boolean isImported(JsonObject config) {
        return config != null && config.has("imported") && config.get("imported").isJsonPrimitive()
                && config.get("imported").getAsBoolean();
    }

    public synchronized ConfigMetadata metadata(String configName) {
        return metadata.read(ProfileFiles.displaySource(getConfigFile(configName).toPath()));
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
                switched = actions.io(() -> Arrays.stream(listConfigNames())
                                .filter(n -> !n.equalsIgnoreCase("default")).findFirst().orElse(null))
                        .thenCompose(fallback -> fallback == null ? completedFuture(revision == expected)
                                : reloadFromDisk(fallback, expected));
            }
            return switched.thenCompose(ok -> {
                if (!ok) return completedFuture(false);
                return actions.io(() -> deleteFiles(file.toPath())).thenApply(deleted -> {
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
                            applyWithRollback(ConfigSnapshot.prepare(defaults, moduleSupplier.get(), menu),
                                    buildCurrentConfigJson(), false);
                            recoveredFromBackup = false;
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

    private static boolean deleteFiles(Path target) {
        try {
            Path staged = JsonFiles.temporary(target);
            if (Files.isRegularFile(staged)) Files.deleteIfExists(staged);
            Files.deleteIfExists(backup(target));
            Files.deleteIfExists(target);
            return true;
        } catch (IOException ex) {
            LOG.error("Could not delete {}", target, ex);
            return false;
        }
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
        Path marker = file.equals(active) ? currentConfigFile.toPath() : null;
        return operation(background, false, () -> actions.io(() -> nameAvailable(newName, active)
                && moveProfile(from, to, marker, newName)).thenApply(moved -> {
            invalidateConfigList();
            if (!moved) return false;
            if (marker != null) select(newName);
            if (oldName.equals(failedProfile)) failedProfile = newName;
            if (oldName.equals(unsupportedProfile)) unsupportedProfile = newName;
            if (oldName.equals(recoveryProfile)) recoveryProfile = newName;
            metadata.invalidate(from);
            metadata.invalidate(to);
            return true;
        }));
    }

    private static boolean moveProfile(Path from, Path to, Path marker, String newName) {
        List<Path> sources = ProfileFiles.generations(from);
        List<Path> targets = ProfileFiles.generations(to);
        List<Integer> moved = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < sources.size(); i++) {
                Path source = sources.get(i);
                if (Files.notExists(source)) continue;
                if (!Files.isRegularFile(source)) throw new IOException("Not a profile file: " + source);
                Files.move(source, targets.get(i));
                moved.add(i);
            }
            if (moved.isEmpty()) return false;
            if (marker != null) {
                if (!saveActiveName(marker, newName)) throw new IOException("Could not update active config metadata");
                if (!writeActiveName(backup(marker), newName, false)) {
                    LOG.warn("Could not refresh active config metadata backup after rename to {}", newName);
                }
            }
            return true;
        } catch (IOException ex) {
            for (int index : moved.reversed()) undoMove(targets.get(index), sources.get(index), ex);
            LOG.error("Could not rename {} to {}", from, to, ex);
            return false;
        }
    }

    private static void undoMove(Path from, Path to, IOException failure) {
        try {
            Files.move(from, to);
        } catch (IOException rollback) {
            failure.addSuppressed(rollback);
        }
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
        return operation(background, null, () -> actions.io(() -> nextNewConfigName("new-config", active))
                .thenCompose(name -> {
                    if (name == null || revision != expected) return completedFuture(null);
                    return activate(name, null, buildCurrentConfigJson(), false).thenApply(ok -> ok ? name : null);
                }));
    }

    private String nextNewConfigName(String prefix, File active) {
        String[] entries = configsDir.list();
        if (entries == null) {
            LOG.warn("Cannot list config directory {}", configsDir);
            return null;
        }
        // Each entry can reserve one name, plus the active profile before its first save.
        for (int index = 1; index <= entries.length + 2; index++) {
            String candidate = prefix + index;
            if (nameAvailable(candidate, active)) return candidate;
        }
        LOG.warn("Could not reserve a new config name in {}", configsDir);
        return null;
    }
}
