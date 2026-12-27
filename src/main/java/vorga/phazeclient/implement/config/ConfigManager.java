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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static vorga.phazeclient.implement.config.JsonFiles.GSON;
import static vorga.phazeclient.implement.config.JsonFiles.backup;

public final class ConfigManager {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigManager.class);
    private static final String SHARE_PREFIX = "PHAZE1:";
    private static final Executor AUTOSAVE_WRITER = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("phaze-config-save").daemon().factory());
    private static final class Holder {
        private static final ConfigManager INSTANCE = new ConfigManager();
    }

    private final File configsDir;
    private final File currentConfigFile;
    private final Supplier<List<Module>> moduleSupplier;
    private final Executor writer;
    private final MenuPreferences menu;
    private final ConfigMetadata.Cache metadata = new ConfigMetadata.Cache();
    private CompletableFuture<Boolean> pendingSave;
    private boolean saveNextTick;
    private File currentConfig;
    private String currentConfigName = "default";
    private boolean shutdownSaved;
    private boolean activeLoaded;
    private boolean recoveredFromBackup;
    private String recoveryProfile;
    private String failedProfile;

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
        this.menu = menu;
        this.writer = writer;
        this.moduleSupplier = moduleSupplier;
        File configDir = new File(minecraftDir, "Phaze");
        configsDir = new File(configDir, "configs");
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
        activeLoaded = Files.notExists(currentConfig.toPath()) && Files.notExists(backup(currentConfig.toPath()));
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
        if (isLoadingConfig || shutdownSaved || !validName(name)) return;
        finishAutoSave();
        File target = getConfigFile(name);
        if (target.equals(currentConfig) && activeLoaded) {
            if (saveActiveName(name)) select(name);
            return;
        }
        if (!Files.notExists(target.toPath()) || !Files.notExists(backup(target.toPath()))) {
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
        if (isLoadingConfig || shutdownSaved) return;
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
        JsonObject existing = recovered ? null : JsonFiles.read(path);
        JsonObject markerSource = existing != null ? existing : JsonFiles.read(backup(path));
        if (isImported(markerSource)) snapshot.addProperty("imported", true);
        return JsonFiles.write(path, snapshot, existing != null);
    }

    public void saveConfig(String configName) {
        save(getConfigFile(configName));
    }

    public synchronized String exportCurrentToString() {
        return exportConfigToString(currentConfigName);
    }

    /** Preserve unsaved edits only for the active card. Never substitute it for a missing selection. */
    public synchronized String exportConfigToString(String name) {
        if (!validName(name)) return null;
        try {
            JsonObject config;
            if (getConfigFile(name).equals(currentConfig) && activeLoaded) {
                config = buildCurrentConfigJson();
            } else {
                config = JsonFiles.read(getConfigFile(name).toPath());
                if (config == null) return null;
                ConfigSnapshot.prepare(config.deepCopy(), moduleSupplier.get(), menu);
                config.remove("imported");
            }
            ConfigSharing.filterDocument(config);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
                gz.write(GSON.toJson(config).getBytes(StandardCharsets.UTF_8));
            }
            return SHARE_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(out.toByteArray());
        } catch (IOException | RuntimeException ex) {
            LOG.error("Could not export config {}", name, ex);
            return null;
        }
    }

    public String importFromString(String shareString) {
        return importFromString(shareString, null);
    }

    public synchronized String importFromString(String shareString, String preferredName) {
        if (isLoadingConfig || shutdownSaved || shareString == null) return null;
        String trimmed = shareString.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() > 1) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (!trimmed.startsWith(SHARE_PREFIX)) return null;
        try {
            byte[] gz = Base64.getDecoder().decode(trimmed.substring(SHARE_PREFIX.length()));
            JsonObject parsed;
            try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
                parsed = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
            }
            if (parsed == null) return null;
            parsed.addProperty("imported", true);
            String name = pickImportName(preferredName);
            List<Module> modules = moduleSupplier.get();
            ConfigSharing.prepareImport(parsed, modules);
            Runnable apply = ConfigSnapshot.prepare(parsed.deepCopy(), modules, menu);
            if (!activate(name, apply, parsed, false)) return null;
            // Local account values live only in memory until the first normal save of the sanitized share.
            // Protect them from an immediate click on the active card, including for legacy imports.
            markDirty();
            return name;
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Could not import config", ex);
            return null;
        }
    }

    private boolean nameAvailable(String name) {
        File file = getConfigFile(name);
        return !file.equals(currentConfig) && Files.notExists(file.toPath()) && Files.notExists(backup(file.toPath()));
    }

    private String pickImportName(String preferredName) {
        if (preferredName != null) {
            String sanitised = preferredName.trim();
            if (!sanitised.isEmpty()
                    && sanitised.matches("[A-Za-z0-9_\\-]{1,32}")
                    && nameAvailable(sanitised)) {
                return sanitised;
            }
            if (sanitised.matches("[A-Za-z0-9_\\-]{1,30}")) {
                for (int i = 2; i < 1000; i++) {
                    String candidate = sanitised + "_" + i;
                    if (nameAvailable(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return nextImportedName();
    }

    private String nextImportedName() {
        for (int i = 1; i < 1000; i++) {
            String candidate = i == 1 ? "imported" : "imported_" + i;
            if (nameAvailable(candidate)) {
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
        config.addProperty("theme", theme.menuTheme.getSelected());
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
        if (isLoadingConfig || shutdownSaved) {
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
        if (saveCurrentConfigInternal()) {
            shutdownSaved = true;
            autoSaveEnabled = false;
        }
    }

    public synchronized void enableAutoSave() {
        if (!shutdownSaved) autoSaveEnabled = true;
    }

    public synchronized void markDirty() {
        if (autoSaveEnabled && !isLoadingConfig) {
            dirtyAt = System.currentTimeMillis();
        }
    }

    /** Module toggles and key changes skip the slider debounce and share one end-of-tick snapshot. */
    public synchronized void requestAutoSave() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) return;
        saveNextTick = true;
        dirtyAt = System.currentTimeMillis();
    }

    public synchronized void flushIfDirty() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved || !activeLoaded) return;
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
            pendingSave = CompletableFuture.supplyAsync(() -> publishSnapshot(path, snapshot, recovered)
                    && saveActiveName(marker, name), writer);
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

    /** Re-selecting the active card during the autosave delay must not discard an edit. */
    public synchronized boolean loadConfig(String name) {
        if (activeLoaded && (dirtyAt != 0L || pendingSave != null) && validName(name) && getConfigFile(name).equals(currentConfig)) {
            return !isLoadingConfig && !shutdownSaved;
        }
        boolean loaded = reloadFromDisk(name);
        if (!loaded) failedProfile = name;
        return loaded;
    }

    private boolean reloadFromDisk(String name) {
        if (isLoadingConfig || shutdownSaved || !validName(name)) return false;
        if (!finishAutoSave() && getConfigFile(name).equals(currentConfig)) return false;
        Path path = getConfigFile(name).toPath();
        if (name.equals("default") && Files.notExists(path) && Files.notExists(backup(path))) {
            JsonObject defaults = new JsonObject();
            defaults.add("modules", new JsonObject());
            return activate(name, ConfigSnapshot.prepare(defaults, moduleSupplier.get(), menu), null, false);
        }
        Runnable prepared = readSnapshot(path);
        if (prepared != null) return activate(name, prepared, null, false);
        Runnable fallback = readSnapshot(backup(path));
        if (fallback != null) {
            LOG.warn("Restoring {} from its backup", path);
            return activate(name, fallback, null, true);
        }
        LOG.warn("No readable config or backup for {}", path);
        return false;
    }

    private Runnable readSnapshot(Path path) {
        JsonObject config = JsonFiles.read(path);
        if (config == null) return null;
        try {
            return ConfigSnapshot.prepare(config, moduleSupplier.get(), menu);
        } catch (RuntimeException ex) {
            LOG.warn("Invalid config {}", path, ex);
            return null;
        }
    }

    /** The caller holds the manager lock. Keep dirtyAt and the active file intact on any failure. */
    private boolean activate(String name, Runnable prepared, JsonObject newFile, boolean recovered) {
        finishAutoSave();
        isLoadingConfig = true;
        File target = getConfigFile(name);
        boolean switching = !target.equals(currentConfig);
        boolean created = false;
        boolean committed = false;
        try {
            JsonObject previous = prepared == null ? newFile.deepCopy() : buildCurrentConfigJson();
            if (switching && activeLoaded && !writeSnapshot(currentConfig, previous)) {
                dirtyAt = System.currentTimeMillis();
                return false;
            }
            if (newFile != null) {
                if (!nameAvailable(name) || !JsonFiles.write(target.toPath(), newFile, false)) return false;
                created = true;
            }
            if (switching && !saveActiveName(name)) return false;
            // A copy is already live. Reapplying it would unnecessarily reset modules and their transient state.
            if (prepared != null) ConfigEffects.apply(() -> {
                try {
                    if (newFile == null) applyInCodeDefaults();
                    else resetDefaults(true);
                    prepared.run();
                } catch (RuntimeException failure) {
                    if (switching && !saveActiveName(currentConfigName)) LOG.error("Could not restore active profile metadata");
                    try {
                        applyConfigJson(previous);
                    } catch (RuntimeException rollback) {
                        failure.addSuppressed(rollback);
                    }
                    throw failure;
                }
            });
            select(name);
            activeLoaded = true;
            recoveredFromBackup = recovered;
            if (name.equals(failedProfile)) failedProfile = null;
            saveNextTick = false;
            dirtyAt = 0L;
            committed = true;
            return true;
        } catch (RuntimeException ex) {
            LOG.error("Could not activate config {}", name, ex);
            return false;
        } finally {
            isLoadingConfig = false;
            if (created) {
                if (!committed) deleteFiles(target.toPath());
                metadata.invalidate(target.toPath());
                invalidateConfigList();
            }
        }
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
        if (isLoadingConfig || shutdownSaved || reloadFromDisk(currentConfigName) || activeLoaded) return;
        // Initial load failed for both copies. Keep both untouched, including on the next shutdown.
        failedProfile = currentConfigName;
        String replacement = nextNewConfigName("recovered-");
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

    public synchronized String getRecoveryProfile() {
        return recoveryProfile;
    }

    public String[] getConfigList() {
        ConfigListSnapshot snapshot = configListSnapshot;
        long now = System.nanoTime();
        if (snapshot != null && now - snapshot.checkedNs() < CONFIG_LIST_RECHECK_NS) {
            return snapshot.names().clone();
        }
        long generation = configListGeneration.get();
        long stamp = configsDir.lastModified();
        String[] names = snapshot != null && stamp != 0L && stamp == snapshot.directoryStamp()
                ? snapshot.names()
                : listConfigNames();
        if (configListGeneration.get() == generation) {
            configListSnapshot = new ConfigListSnapshot(names, stamp, now);
        }
        return names.clone();
    }

    private record ConfigListSnapshot(String[] names, long directoryStamp, long checkedNs) {}

    private static final long CONFIG_LIST_RECHECK_NS = 250_000_000L;
    private volatile ConfigListSnapshot configListSnapshot;
    private final java.util.concurrent.atomic.AtomicLong configListGeneration = new java.util.concurrent.atomic.AtomicLong();

    private void invalidateConfigList() {
        configListGeneration.incrementAndGet();
        configListSnapshot = null;
    }

    private String[] listConfigNames() {
        File[] files = configsDir.listFiles((dir, name) -> name.endsWith(".Phaze"));

        Set<String> uniqueNames = new LinkedHashSet<>();
        uniqueNames.add("default");
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) uniqueNames.add(file.getName().substring(0, file.getName().length() - ".Phaze".length()));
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
        return getConfigFile(configName).exists();
    }

    private static boolean isImported(JsonObject config) {
        return config != null && config.has("imported") && config.get("imported").isJsonPrimitive()
                && config.get("imported").getAsBoolean();
    }

    public synchronized ConfigMetadata metadata(String configName) {
        return metadata.read(getConfigFile(configName).toPath());
    }

    public boolean isImportedConfig(String configName) {
        return metadata(configName).imported();
    }

    public synchronized void deleteConfig(String configName) {
        if (isLoadingConfig || shutdownSaved || !validName(configName)) return;
        finishAutoSave();
        File file = getConfigFile(configName);
        if (file.equals(currentConfig)) {
            String fallback = "default";
            if (file.equals(getConfigFile(fallback))) {
                fallback = Arrays.stream(getConfigList()).filter(n -> !n.equalsIgnoreCase("default"))
                        .findFirst().orElse(null);
            }
            if (fallback != null && !loadConfig(fallback)) return;
        }
        if (deleteFiles(file.toPath())) {
            metadata.invalidate(file.toPath());
            if (configName.equals(failedProfile)) failedProfile = null;
            if (configName.equals(recoveryProfile)) recoveryProfile = null;
            if (file.equals(currentConfig)) loadCurrentConfig();
        }
        invalidateConfigList();
    }

    private static boolean deleteFiles(Path target) {
        try {
            Files.deleteIfExists(backup(target));
            Files.deleteIfExists(target);
            return true;
        } catch (IOException ex) {
            LOG.error("Could not delete {}", target, ex);
            return false;
        }
    }

    public synchronized boolean renameConfig(String oldName, String newName) {
        if (isLoadingConfig || shutdownSaved || !validName(oldName) || !validName(newName) || !nameAvailable(newName)) return false;
        finishAutoSave();
        File file = getConfigFile(oldName);
        Path from = file.toPath();
        Path to = getConfigFile(newName).toPath();
        if (!Files.isRegularFile(from)) return false;
        boolean moved = false;
        boolean movedBackup = false;
        try {
            Files.move(from, to);
            moved = true;
            if (Files.exists(backup(from))) {
                Files.move(backup(from), backup(to));
                movedBackup = true;
            }
            if (file.equals(currentConfig)) {
                if (!saveActiveName(newName)) throw new IOException("Could not update active config metadata");
                select(newName);
                // Rotation copied the obsolete name. The safety copy must also resolve after renaming.
                if (!writeActiveName(backup(currentConfigFile.toPath()), newName, false)) {
                    LOG.warn("Could not refresh active config metadata backup after rename to {}", newName);
                }
            }
            if (oldName.equals(failedProfile)) failedProfile = newName;
            if (oldName.equals(recoveryProfile)) recoveryProfile = newName;
            metadata.invalidate(from);
            metadata.invalidate(to);
            return true;
        } catch (IOException ex) {
            if (moved) undoMove(to, from, ex);
            if (movedBackup) undoMove(backup(to), backup(from), ex);
            LOG.error("Could not rename {} to {}", from, to, ex);
            return false;
        } finally {
            invalidateConfigList();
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
        if (isLoadingConfig || shutdownSaved) return null;
        String name = nextNewConfigName("new-config");
        if (name == null) return null;
        try {
            JsonObject snapshot = buildCurrentConfigJson();
            return activate(name, null, snapshot, false) ? name : null;
        } catch (RuntimeException ex) {
            LOG.error("Could not create config {}", name, ex);
            return null;
        }
    }

    private String nextNewConfigName(String prefix) {
        String[] entries = configsDir.list();
        if (entries == null) {
            LOG.warn("Cannot list config directory {}", configsDir);
            return null;
        }
        // Each entry can reserve one name, plus the active profile before its first save.
        for (int index = 1; index <= entries.length + 2; index++) {
            String candidate = prefix + index;
            if (nameAvailable(candidate)) return candidate;
        }
        LOG.warn("Could not reserve a new config name in {}", configsDir);
        return null;
    }
}
