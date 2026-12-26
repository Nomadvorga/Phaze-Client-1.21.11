package vorga.phazeclient.implement.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.menu.MenuUiSettings;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

public final class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final class Holder {
        private static final ConfigManager INSTANCE = new ConfigManager();
    }

    private final File configDir;
    private final File configsDir;
    private final File filesDir;
    private final File currentConfigFile;
    private final Supplier<List<Module>> moduleSupplier;
    private File currentConfig;
    private String currentConfigName = "default";
    private boolean shutdownSaved;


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
        this.moduleSupplier = moduleSupplier;
        configDir = new File(minecraftDir, "Phaze");
        configsDir = new File(configDir, "configs");
        filesDir = new File(configDir, "files");
        currentConfigFile = new File(filesDir, "current_config.json");

        initDirectories();
        loadCurrentConfigName();
        currentConfig = getConfigFile(currentConfigName);
    }

    private void initDirectories() {
        if (!configDir.exists()) {
            configDir.mkdirs();
        }
        if (!configsDir.exists()) {
            configsDir.mkdirs();
        }
        if (!filesDir.exists()) {
            filesDir.mkdirs();
        }
    }

    private void loadCurrentConfigName() {
        JsonObject json = readConfigFile(currentConfigFile);
        if (json == null) {
            json = readConfigFile(new File(filesDir, currentConfigFile.getName() + ".bak"));
        }
        try {
            if (json != null && json.has("current_config")) {
                currentConfigName = json.get("current_config").getAsString();
            }
            if (currentConfigName == null || currentConfigName.isEmpty()) currentConfigName = "default";
        } catch (RuntimeException ignored) {
            currentConfigName = "default";
        }
    }

    private boolean saveCurrentConfigName() {
        JsonObject json = new JsonObject();
        json.addProperty("current_config", currentConfigName);
        return writeConfigJson(currentConfigFile, json, false);
    }

    public synchronized String getCurrentConfigName() {
        return currentConfigName;
    }

    public synchronized void setCurrentConfigName(String name) {
        this.currentConfigName = name;
        saveCurrentConfigName();
    }

    public File getConfigsDir() {
        return configsDir;
    }

    public File getConfigFile(String configName) {
        return new File(configsDir, configName + ".Phaze");
    }

    public synchronized void save(File configFile) {
        if (!isLoadingConfig && !shutdownSaved) {
            saveSnapshot(configFile);
        }
    }

    private boolean saveSnapshot(File configFile) {
        return writeConfigJson(configFile, buildCurrentConfigJson(), true);
    }

    private boolean writeConfigJson(File configFile, JsonObject config, boolean preserveImported) {
        Path target = configFile.toPath();
        Path tmp = target.resolveSibling(configFile.getName() + ".tmp");
        Path bak = target.resolveSibling(configFile.getName() + ".bak");
        JsonObject existing = readConfigFile(configFile);

        if (preserveImported) {
            try {
                JsonObject markerSource = existing != null ? existing : readConfigFile(bak.toFile());
                if (markerSource != null && markerSource.has("imported")
                        && markerSource.get("imported").getAsBoolean()) {
                    config.addProperty("imported", true);
                }
            } catch (Throwable ignored) {
            }
        }

        try {
            try (Writer writer = new BufferedWriter(new FileWriter(tmp.toFile()), 64 * 1024)) {
                GSON.toJson(config, writer);
            }
            if (existing != null) {
                try {
                    Files.copy(target, bak, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicFailed) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            invalidateConfigList();
            return true;
        } catch (IOException e) {
            e.printStackTrace();
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            return false;
        }
    }

    public void saveConfig(String configName) {
        save(getConfigFile(configName));
    }

    public synchronized String exportCurrentToString() {
        try {
            JsonObject config = buildCurrentConfigJson();
            String json = GSON.toJson(config);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(out)) {
                gz.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            String b64 = java.util.Base64.getEncoder().withoutPadding().encodeToString(out.toByteArray());
            return "PHAZE1:" + b64;
        } catch (Throwable t) {
            t.printStackTrace();
            return null;
        }
    }

    public String importFromString(String shareString) {
        return importFromString(shareString, null);
    }

    public synchronized String importFromString(String shareString, String preferredName) {
        if (isLoadingConfig || shutdownSaved) return null;
        if (shareString == null) return null;
        flushNow();
        String trimmed = shareString.trim();
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() > 1) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        if (!trimmed.startsWith("PHAZE1:")) {
            return null;
        }
        try {
            String b64 = trimmed.substring("PHAZE1:".length());
            byte[] gz = java.util.Base64.getDecoder().decode(b64);
            byte[] raw;
            try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(gz))) {
                raw = in.readAllBytes();
            }
            String json = new String(raw, java.nio.charset.StandardCharsets.UTF_8);
            JsonObject parsed = GSON.fromJson(json, JsonObject.class);
            if (parsed == null) {
                return null;
            }
            String name = pickImportName(preferredName);
            File target = getConfigFile(name);
            parsed.addProperty("imported", true);
            if (!writeConfigJson(target, parsed, false)) return null;

            isLoadingConfig = true;
            try {
                currentConfig = target;
                setCurrentConfigName(name);

                applyInCodeDefaults();

                applyConfigJson(parsed);
            } finally {
                dirtyAt = 0L;
                isLoadingConfig = false;
            }
            return name;
        } catch (Throwable t) {
            t.printStackTrace();
            return null;
        }
    }

    private String pickImportName(String preferredName) {
        if (preferredName != null) {
            String sanitised = preferredName.trim();
            if (!sanitised.isEmpty()
                    && sanitised.matches("[A-Za-z0-9_\\-]{1,32}")
                    && !getConfigFile(sanitised).exists()) {
                return sanitised;
            }
            if (sanitised.matches("[A-Za-z0-9_\\-]{1,30}")) {
                for (int i = 2; i < 1000; i++) {
                    String candidate = sanitised + "_" + i;
                    if (!getConfigFile(candidate).exists()) {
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
            if (!getConfigFile(candidate).exists()) {
                return candidate;
            }
        }
        return "imported_" + System.currentTimeMillis();
    }

    private JsonObject buildCurrentConfigJson() {
        JsonObject config = new JsonObject();
        JsonObject modules = new JsonObject();

        for (Module module : moduleSupplier.get()) {
            JsonObject moduleData = new JsonObject();
            moduleData.addProperty("enabled", module.isState());
            moduleData.addProperty("key", module.getKey());

            if (module instanceof RectHudModule rectHudModule) {
                moduleData.addProperty("hud_x_ratio", rectHudModule.getHudXRatio());
                moduleData.addProperty("hud_y_ratio", rectHudModule.getHudYRatio());
                moduleData.addProperty("hud_x", rectHudModule.getHudX());
                moduleData.addProperty("hud_y", rectHudModule.getHudY());
                moduleData.addProperty("hud_ref_w", rectHudModule.getHudRefWidth());
                moduleData.addProperty("hud_ref_h", rectHudModule.getHudRefHeight());
                moduleData.addProperty("hud_scale", rectHudModule.getHudScale());
                if (rectHudModule.followsHudAnchor()) moduleData.addProperty("hud_auto_position", true);
                moduleData.addProperty("hud_layout_w", rectHudModule.getHudLayoutWidth());
                moduleData.addProperty("hud_layout_h", rectHudModule.getHudLayoutHeight());
                if (rectHudModule instanceof ScoreboardHud sidebar) {
                    moduleData.addProperty("hud_auto_position", !sidebar.isPositionInitialized());
                }
                if (rectHudModule instanceof BossBarHud bossBar) {
                    moduleData.addProperty("hud_auto_position", bossBar.isHudPositionAutomatic());
                }
            } else if (module instanceof ArmorHud armorHud) {
                moduleData.addProperty("hud_x_ratio", armorHud.getHudXRatio());
                moduleData.addProperty("hud_y_ratio", armorHud.getHudYRatio());
                moduleData.addProperty("hud_x", armorHud.getHudX());
                moduleData.addProperty("hud_y", armorHud.getHudY());
                moduleData.addProperty("hud_ref_w", armorHud.getHudRefWidth());
                moduleData.addProperty("hud_ref_h", armorHud.getHudRefHeight());
                moduleData.addProperty("hud_scale", armorHud.getHudScale());
                if (armorHud.followsHudAnchor()) moduleData.addProperty("hud_auto_position", true);
                moduleData.addProperty("hud_layout_w", armorHud.getHudLayoutWidth());
                moduleData.addProperty("hud_layout_h", armorHud.getHudLayoutHeight());
            }

            JsonObject settings = new JsonObject();
            for (Setting setting : module.settings()) {
                try {
                    serializeSetting(setting, settings);
                } catch (Throwable t) {
                    System.err.println("[Phaze] failed to serialize setting " + setting.getRawName()
                            + " of " + module.getName() + ": " + t);
                }
            }
            moduleData.add("settings", settings);
            modules.add(module.getName(), moduleData);
        }

        config.add("modules", modules);
        vorga.phazeclient.implement.features.modules.client.Theme theme = vorga.phazeclient.implement.features.modules.client.Theme.getInstance();
        config.addProperty("theme", theme.menuTheme.getSelected());
        config.addProperty("blurRadius", theme.blurRadius.getValue());
        config.addProperty("menuPanoramaSpeed", MenuUiSettings.getInstance().getPanoramaSpeed());
        config.addProperty("menuGuiFpsLimit", MenuUiSettings.getInstance().getGuiFpsLimit());
        config.addProperty("menuGuiScale", MenuUiSettings.getInstance().getGuiScale());
        config.addProperty("menuPanoramaPreset", MenuUiSettings.getInstance().getSelectedPanoramaPresetId());
        config.addProperty("customMainMenuEnabled", MenuUiSettings.getInstance().isCustomMainMenuEnabled());
        config.addProperty("menuPanoramaSpeedScaleVersion", MenuUiSettings.PANORAMA_SPEED_SCALE_VERSION);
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
        if (currentConfig != null) {
            if (saveSnapshot(currentConfig) && saveCurrentConfigName()) {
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

    public synchronized void flushIfDirty() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) {
            return;
        }
        long ts = dirtyAt;
        if (ts == 0L) {
            return;
        }
        if (System.currentTimeMillis() - ts < AUTOSAVE_DEBOUNCE_MS) {
            return;
        }
        saveCurrentConfig();
    }

    public synchronized void flushNow() {
        if (!autoSaveEnabled || isLoadingConfig || shutdownSaved) {
            return;
        }
        saveCurrentConfig();
    }

    public synchronized void loadConfig(String configName) {
        if (isLoadingConfig || shutdownSaved) return;
        isLoadingConfig = true;
        try {
            loadConfigInternal(configName);
        } finally {
            dirtyAt = 0L;
            isLoadingConfig = false;
        }
    }

    private void loadConfigInternal(String configName) {
        if (currentConfig != null && currentConfig.exists() && !currentConfigName.equals(configName)) {
            saveSnapshot(currentConfig);
        }

        File configFile = getConfigFile(configName);

        applyInCodeDefaults();

        JsonObject config = readConfigFile(configFile);
        File backupFile = new File(configFile.getParentFile(), configFile.getName() + ".bak");
        if (config == null && backupFile.exists()) {
            System.err.println("[Phaze] primary config '" + configFile.getName()
                    + "' unreadable, falling back to .bak");
            config = readConfigFile(backupFile);
        }

        currentConfig = configFile;
        setCurrentConfigName(configName);

        if (config == null) {
            return;
        }

        applyConfigJson(config);
    }

    private void applyConfigJson(JsonObject config) {
        try {
            pendingScreenRefWidth = config.has("screen_w") ? config.get("screen_w").getAsInt() : -1;
            pendingScreenRefHeight = config.has("screen_h") ? config.get("screen_h").getAsInt() : -1;
            boolean needsScreenReference = pendingScreenRefWidth <= 0 || pendingScreenRefHeight <= 0;

            if (config.has("modules")) {
                JsonObject modules = config.getAsJsonObject("modules");
                for (Module module : moduleSupplier.get()) {
                    try {
                        loadModule(module, modules);

            if (needsScreenReference) {
                markDirty();
            }
        } catch (Throwable t) {
                        System.err.println("[Phaze] failed to load module '"
                                + module.getName() + "' from config: " + t);
                    }
                }
            }

            if (config.has("theme")) {
                try {
                    String theme = config.get("theme").getAsString();
                    vorga.phazeclient.implement.features.modules.client.Theme.getInstance().menuTheme.setSelected(theme);
                } catch (Throwable ignored) {}
            }

            if (config.has("blurRadius")) {
                try {
                    float blurRadius = config.get("blurRadius").getAsFloat();
                    vorga.phazeclient.implement.features.modules.client.Theme.getInstance().blurRadius.setValue(blurRadius);
                } catch (Throwable ignored) {}
            }

            double panoramaSpeed = MenuUiSettings.DEFAULT_PANORAMA_SPEED;
            if (config.has("menuPanoramaSpeed")) {
                try {
                    panoramaSpeed = config.get("menuPanoramaSpeed").getAsDouble();
                } catch (Throwable ignored) {}
            }

            int guiFpsLimit = MenuUiSettings.DEFAULT_GUI_FPS_LIMIT;
            if (config.has("menuGuiFpsLimit")) {
                try {
                    guiFpsLimit = config.get("menuGuiFpsLimit").getAsInt();
                } catch (Throwable ignored) {}
            }

            float guiScale = MenuUiSettings.DEFAULT_GUI_SCALE;
            if (config.has("menuGuiScale")) {
                try { guiScale = config.get("menuGuiScale").getAsFloat(); } catch (Throwable ignored) {}
            }

            String panoramaPreset = MenuUiSettings.DEFAULT_PANORAMA_PRESET_ID;
            if (config.has("menuPanoramaPreset")) {
                try {
                    panoramaPreset = config.get("menuPanoramaPreset").getAsString();
                } catch (Throwable ignored) {}
            }

            boolean customMainMenuEnabled = MenuUiSettings.DEFAULT_CUSTOM_MAIN_MENU_ENABLED;
            if (config.has("customMainMenuEnabled")) {
                try {
                    customMainMenuEnabled = config.get("customMainMenuEnabled").getAsBoolean();
                } catch (Throwable ignored) {}
            }

            int panoramaSpeedScaleVersion = 1;
            if (config.has("menuPanoramaSpeedScaleVersion")) {
                try {
                    panoramaSpeedScaleVersion = config.get("menuPanoramaSpeedScaleVersion").getAsInt();
                } catch (Throwable ignored) {}
            }

            if (panoramaSpeedScaleVersion >= MenuUiSettings.PANORAMA_SPEED_SCALE_VERSION) {
                MenuUiSettings.getInstance().applyConfig(panoramaSpeed, guiFpsLimit, guiScale, panoramaPreset, customMainMenuEnabled);
            } else if (panoramaSpeedScaleVersion == 2) {
                MenuUiSettings.getInstance().applyLegacyScaleV2Config(panoramaSpeed, guiFpsLimit, panoramaPreset, customMainMenuEnabled);
            } else {
                MenuUiSettings.getInstance().applyLegacyScaleV1Config(panoramaSpeed, guiFpsLimit, panoramaPreset, customMainMenuEnabled);
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private void loadConfigInternalLegacyApply(JsonObject config) {
        try {
            pendingScreenRefWidth = config.has("screen_w") ? config.get("screen_w").getAsInt() : -1;
            pendingScreenRefHeight = config.has("screen_h") ? config.get("screen_h").getAsInt() : -1;

            if (config.has("modules")) {
                JsonObject modules = config.getAsJsonObject("modules");
                for (Module module : moduleSupplier.get()) {
                    try {
                        loadModule(module, modules);
                    } catch (Throwable t) {
                        System.err.println("[Phaze] failed to load module '"
                                + module.getName() + "' from config: " + t);
                    }
                }
            }

            if (config.has("theme")) {
                try {
                    String theme = config.get("theme").getAsString();
                    vorga.phazeclient.implement.features.modules.client.Theme.getInstance().menuTheme.setSelected(theme);
                } catch (Throwable ignored) {}
            }

            if (config.has("blurRadius")) {
                try {
                    float blurRadius = config.get("blurRadius").getAsFloat();
                    vorga.phazeclient.implement.features.modules.client.Theme.getInstance().blurRadius.setValue(blurRadius);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    private void applyInCodeDefaults() {
        for (Module module : moduleSupplier.get()) {
            if (module.isState() != module.isEnabledByDefault()) {
                module.restoreState(module.isEnabledByDefault());
            }
            module.setKey(0);
            resetSettingsRecursive(module.settings());
            if (module instanceof RectHudModule rectHudModule) {
                rectHudModule.resetHudTransform();
            } else if (module instanceof ArmorHud armorHud) {
                armorHud.resetHudTransform();
            }
        }
        vorga.phazeclient.implement.features.modules.client.Theme.getInstance().menuTheme.setSelected("Blue");
        vorga.phazeclient.implement.features.modules.client.Theme.getInstance().blurRadius.setValue(5.0F);
        MenuUiSettings.getInstance().resetToDefaults();
    }

    private void resetSettingsRecursive(List<? extends Setting> settings) {
        if (settings == null) return;
        for (Setting setting : settings) {
            try {
                setting.reset();
                if (setting instanceof GroupSetting group) {
                    resetSettingsRecursive(group.getSubSettings());
                }
            } catch (Throwable ignored) {
            }
        }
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

    private int pendingScreenRefWidth = -1;
    private int pendingScreenRefHeight = -1;

    private JsonObject readConfigFile(File file) {
        if (file == null || !file.exists()) {
            return null;
        }
        try (Reader reader = new FileReader(file)) {
            JsonObject parsed = GSON.fromJson(reader, JsonObject.class);
            return parsed;
        } catch (JsonSyntaxException | IOException e) {
            System.err.println("[Phaze] could not parse config file '"
                    + file.getAbsolutePath() + "': " + e);
            return null;
        }
    }

    private void loadModule(Module module, JsonObject modules) {
        boolean hasModuleData = modules.has(module.getName())
                && modules.get(module.getName()).isJsonObject();
        JsonObject moduleData = hasModuleData ? modules.getAsJsonObject(module.getName()) : null;
        if (hasModuleData && module instanceof BossBarHud) {
            moduleData = BossBarHud.migrateLegacyData(moduleData);
        }

        if (module.isShowEnable()) {
            boolean enabled = hasModuleData && moduleData.has("enabled")
                    ? moduleData.get("enabled").getAsBoolean()
                    : module.isEnabledByDefault();
            module.restoreState(enabled);
        }

        if (hasModuleData && moduleData.has("key")) {
            module.setKey(moduleData.get("key").getAsInt());
        }

        if (hasModuleData && moduleData.has("settings") && moduleData.get("settings").isJsonObject()) {
            JsonObject settings = moduleData.getAsJsonObject("settings");
            if (module instanceof vorga.phazeclient.implement.features.modules.client.Theme theme) {
                theme.migrateCosmeticVisibility(settings);
            }
            if (module instanceof RectHudModule || module instanceof ArmorHud) {
                settings = vorga.phazeclient.api.system.hud.HudBackgroundSettings.migrate(settings);
            }
            if (module instanceof vorga.phazeclient.implement.features.modules.other.LowHealthWarning) {
                settings = vorga.phazeclient.implement.features.modules.other.LowHealthWarning.migrateLegacySettings(settings);
            }
            for (Setting setting : module.settings()) {
                try {
                    deserializeSetting(setting, settings);
                } catch (Exception ignored) {
                }
            }
        }

        if (module instanceof RectHudModule rectHudModule) {
            if (!hasModuleData) {
                rectHudModule.resetHudTransform();
            } else {
                rectHudModule.setHudLayoutSize(0, 0);
                if (moduleData.has("hud_layout_w") && moduleData.has("hud_layout_h")
                        && moduleData.has("hud_x") && moduleData.has("hud_y")
                        && moduleData.has("hud_ref_w") && moduleData.has("hud_ref_h")) {
                    rectHudModule.setHudPosition(moduleData.get("hud_x").getAsFloat(), moduleData.get("hud_y").getAsFloat(),
                            moduleData.get("hud_ref_w").getAsInt(), moduleData.get("hud_ref_h").getAsInt());
                    rectHudModule.setHudLayoutSize(moduleData.get("hud_layout_w").getAsFloat(), moduleData.get("hud_layout_h").getAsFloat());
                } else if (moduleData.has("hud_x_ratio") && moduleData.has("hud_y_ratio")) {
                    rectHudModule.setHudPositionRatio(
                            moduleData.get("hud_x_ratio").getAsFloat(),
                            moduleData.get("hud_y_ratio").getAsFloat());
                } else if (moduleData.has("hud_x") && moduleData.has("hud_y")
                        && moduleData.has("hud_ref_w") && moduleData.has("hud_ref_h")) {
                    rectHudModule.setHudPosition(
                            moduleData.get("hud_x").getAsFloat(),
                            moduleData.get("hud_y").getAsFloat(),
                            moduleData.get("hud_ref_w").getAsInt(),
                            moduleData.get("hud_ref_h").getAsInt());
                                } else if (moduleData.has("hud_x") && moduleData.has("hud_y")) {
                    rectHudModule.setHudPosition(
                            moduleData.get("hud_x").getAsFloat(),
                            moduleData.get("hud_y").getAsFloat(),
                            pendingScreenRefWidth, pendingScreenRefHeight);
                } else {
                    rectHudModule.resetHudTransform();
                }
                if (moduleData.has("hud_scale")) {
                    rectHudModule.setHudScale(moduleData.get("hud_scale").getAsFloat());
                }
                if (moduleData.has("hud_auto_position") && moduleData.get("hud_auto_position").getAsBoolean()) {
                    rectHudModule.restoreHudAnchor();
                }
                if (rectHudModule instanceof ScoreboardHud sidebar) {
                    sidebar.restorePositionMode(moduleData.has("hud_auto_position")
                            ? moduleData.get("hud_auto_position").getAsBoolean() : null);
                }
                if (rectHudModule instanceof BossBarHud bossBar && moduleData.has("hud_auto_position")
                        && moduleData.get("hud_auto_position").getAsBoolean()) {
                    bossBar.resetAutomaticPosition();
                }
            }
        } else if (module instanceof ArmorHud armorHud) {
            if (!hasModuleData) {
                armorHud.resetHudTransform();
            } else {
                armorHud.setHudLayoutSize(0, 0);
                if (moduleData.has("hud_layout_w") && moduleData.has("hud_layout_h")
                        && moduleData.has("hud_x") && moduleData.has("hud_y")
                        && moduleData.has("hud_ref_w") && moduleData.has("hud_ref_h")) {
                    armorHud.setHudPosition(moduleData.get("hud_x").getAsFloat(), moduleData.get("hud_y").getAsFloat(),
                            moduleData.get("hud_ref_w").getAsInt(), moduleData.get("hud_ref_h").getAsInt());
                    armorHud.setHudLayoutSize(moduleData.get("hud_layout_w").getAsFloat(), moduleData.get("hud_layout_h").getAsFloat());
                } else if (moduleData.has("hud_x_ratio") && moduleData.has("hud_y_ratio")) {
                    armorHud.setHudPositionRatio(
                            moduleData.get("hud_x_ratio").getAsFloat(),
                            moduleData.get("hud_y_ratio").getAsFloat());
                } else if (moduleData.has("hud_x") && moduleData.has("hud_y")
                        && moduleData.has("hud_ref_w") && moduleData.has("hud_ref_h")) {
                    armorHud.setHudPosition(
                            moduleData.get("hud_x").getAsFloat(),
                            moduleData.get("hud_y").getAsFloat(),
                            moduleData.get("hud_ref_w").getAsInt(),
                            moduleData.get("hud_ref_h").getAsInt());
                                } else if (moduleData.has("hud_x") && moduleData.has("hud_y")) {
                    armorHud.setHudPosition(
                            moduleData.get("hud_x").getAsFloat(),
                            moduleData.get("hud_y").getAsFloat(),
                            pendingScreenRefWidth, pendingScreenRefHeight);
                } else {
                    armorHud.resetHudTransform();
                }
                if (moduleData.has("hud_scale")) {
                    armorHud.setHudScale(moduleData.get("hud_scale").getAsFloat());
                }
                if (moduleData.has("hud_auto_position") && moduleData.get("hud_auto_position").getAsBoolean()) {
                    armorHud.restoreHudAnchor();
                }
            }
        }
    }

    public synchronized void loadCurrentConfig() {
        loadConfig(currentConfigName);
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
                uniqueNames.add(file.getName().replace(".Phaze", ""));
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

    public synchronized boolean isImportedConfig(String configName) {
        File f = getConfigFile(configName);
        if (!f.exists()) return false;
        try (Reader r = new FileReader(f)) {
            JsonObject obj = GSON.fromJson(r, JsonObject.class);
            return obj != null
                    && obj.has("imported")
                    && obj.get("imported").getAsBoolean();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public synchronized void deleteConfig(String configName) {
        if (isLoadingConfig || shutdownSaved) return;
        if (configName == null || configName.isEmpty()) return;

        File configFile = getConfigFile(configName);
        File backupFile = new File(configFile.getParentFile(), configFile.getName() + ".bak");
        boolean wasActive = currentConfigName.equalsIgnoreCase(configName);

        if (wasActive) {
            currentConfig = null;
        }

        try {
            Files.deleteIfExists(configFile.toPath());
        } catch (IOException e) {
            System.err.println("[Phaze] Failed to delete config '"
                    + configFile.getAbsolutePath() + "': " + e.getMessage());
        }
        try {
            Files.deleteIfExists(backupFile.toPath());
        } catch (IOException e) {
            System.err.println("[Phaze] Failed to delete .bak '"
                    + backupFile.getAbsolutePath() + "': " + e.getMessage());
        }
        invalidateConfigList();

        if (wasActive) {
            String fallback = "default";
            if (!getConfigFile(fallback).exists()) {
                String[] remaining = getConfigList();
                for (String name : remaining) {
                    if (!name.equalsIgnoreCase(configName)) {
                        fallback = name;
                        break;
                    }
                }
            }
            loadConfig(fallback);
        }
    }

    public synchronized void renameConfig(String oldName, String newName) {
        if (isLoadingConfig || shutdownSaved) return;
        File oldFile = getConfigFile(oldName);
        File newFile = getConfigFile(newName);
        if (oldFile.exists()) {
            oldFile.renameTo(newFile);
            invalidateConfigList();
        }
    }

    public synchronized String createNewConfig() {
        String name = nextNewConfigName();
        saveConfig(name);
        loadConfig(name);
        return name;
    }

    private String nextNewConfigName() {
        int index = 1;
        while (true) {
            String name = "new-config" + index;
            if (!configExists(name)) {
                return name;
            }
            index++;
        }
    }

    private static void serializeSetting(Setting setting, JsonObject target) {
        if (setting == null || !setting.isSaveToConfig()) {
            return;
        }

        String key = setting.getRawName();

        switch (setting) {
            case BooleanSetting booleanSetting -> target.addProperty(key, booleanSetting.isValue());
            case ValueSetting valueSetting -> target.addProperty(key, valueSetting.getValue());
            case TextSetting textSetting -> {
                String value = textSetting.getText();
                if (value != null) {
                    value = value.replace(" ", "%%").replace("/", "++");
                }
                target.addProperty(key, value);
            }
            case BindSetting bindSetting -> target.addProperty(key, bindSetting.getKey());
            case ColorSetting colorSetting -> target.addProperty(key, colorSetting.getColor());
            case SelectSetting selectSetting -> target.addProperty(key, selectSetting.getSelected());
            case MultiSelectSetting multiSelectSetting -> {
                List<String> selected = multiSelectSetting.getSelected();
                target.addProperty(key, selected == null ? "" : String.join(",", selected));
            }
            case ItemPickerSetting itemPickerSetting -> {
                if (itemPickerSetting.isCustomPicker() && !itemPickerSetting.isActive()) {
                    target.addProperty(key, false);
                    return;
                }
                JsonObject itemObject = new JsonObject();
                itemObject.addProperty("active", itemPickerSetting.isActive());
                itemObject.addProperty("enabled", itemPickerSetting.isEnabled());
                itemObject.addProperty("highlightColor", itemPickerSetting.getHighlightColor());
                itemObject.addProperty("itemId", itemPickerSetting.getItemId());
                itemObject.addProperty("displayName", itemPickerSetting.getDisplayName());
                itemObject.addProperty("matchName", itemPickerSetting.getMatchName());
                target.add(key, itemObject);
            }
            case MultiColorSetting multiColor -> {
                JsonObject colorObject = new JsonObject();
                colorObject.addProperty("selectedColorIndex", multiColor.getSelectedColorIndex());

                JsonArray colorsArray = new JsonArray();
                for (ColorSetting color : multiColor.getAllColors()) {
                    colorsArray.add(color.getColor());
                }
                colorObject.add("colors", colorsArray);
                target.add(key, colorObject);
            }
            case GroupSetting group -> {
                JsonObject groupObject = new JsonObject();
                groupObject.addProperty("state", group.isValue());
                for (Setting subSetting : group.getSubSettings()) {
                    serializeSetting(subSetting, groupObject);
                }
                target.add(key, groupObject);
            }
            default -> {
            }
        }
    }

    private static final Map<String, String[]> LEGACY_KEY_ALIASES = Map.of(
            "Message Animation", new String[]{"Chat Smooth Scroll"},
            "Message Animation Speed", new String[]{"Chat Scroll Speed"}
    );

    private static void deserializeSetting(Setting setting, JsonObject source) {
        if (setting == null || !setting.isSaveToConfig()) {
            return;
        }

        String key = setting.getRawName();
        if (!source.has(key)) {
            String[] aliases = LEGACY_KEY_ALIASES.get(key);
            if (aliases != null) {
                for (String alias : aliases) {
                    if (source.has(alias)) {
                        key = alias;
                        break;
                    }
                }
            }
            if (!source.has(key)) {
                return;
            }
        }
        JsonElement element = source.get(key);
        if (element == null || element.isJsonNull()) {
            return;
        }

        switch (setting) {
            case BooleanSetting booleanSetting -> booleanSetting.setValue(element.getAsBoolean());
            case ValueSetting valueSetting -> valueSetting.setValue(element.getAsFloat());
            case TextSetting textSetting -> {
                String value = element.getAsString();
                if (value != null) {
                    value = value.replace("%%", " ").replace("++", "/");
                }
                textSetting.setSerializedText(value);
            }
            case BindSetting bindSetting -> bindSetting.setKey(element.getAsInt());
            case ColorSetting colorSetting -> colorSetting.setColor(element.getAsInt());
            case SelectSetting selectSetting -> selectSetting.setSelected(element.getAsString());
            case MultiSelectSetting multiSelectSetting -> {
                String value = element.getAsString();
                List<String> selected = new ArrayList<>(Arrays.asList(value.split(",")));
                selected.removeIf(s -> s.isEmpty() || !multiSelectSetting.getList().contains(s));
                multiSelectSetting.setSelected(selected);
            }
            case ItemPickerSetting itemPickerSetting -> {
                if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()) {
                    itemPickerSetting.setEnabled(element.getAsBoolean());
                    return;
                }
                if (!element.isJsonObject()) {
                    return;
                }
                JsonObject itemObject = element.getAsJsonObject();
                String itemId = itemObject.has("itemId") ? itemObject.get("itemId").getAsString() : "";
                String displayName = itemObject.has("displayName") ? itemObject.get("displayName").getAsString() : "";
                String matchName = itemObject.has("matchName") ? itemObject.get("matchName").getAsString() : "";
                boolean enabled = itemObject.has("enabled")
                        ? itemObject.get("enabled").getAsBoolean()
                        : itemPickerSetting.isEnabled();
                int highlightColor = itemObject.has("highlightColor")
                        ? itemObject.get("highlightColor").getAsInt()
                        : itemPickerSetting.getHighlightColor();
                boolean active = itemObject.has("active")
                        ? itemObject.get("active").getAsBoolean()
                        : !itemId.isBlank();
                itemPickerSetting.setSerializedState(active, itemId, displayName, matchName, enabled, highlightColor);
            }
            case MultiColorSetting multiColor -> {
                if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
                    int legacyColor = element.getAsInt();
                    if (multiColor.getColor1() != null) {
                        multiColor.getColor1().setColor(legacyColor);
                    }
                    return;
                }
                JsonObject colorObject = element.getAsJsonObject();
                if (colorObject.has("selectedColorIndex")) {
                    multiColor.setSelectedColorIndex(colorObject.get("selectedColorIndex").getAsInt());
                }
                if (colorObject.has("colors")) {
                    JsonArray colorsArray = colorObject.getAsJsonArray("colors");
                    List<ColorSetting> colorSettings = multiColor.getAllColors();
                    int n = Math.min(colorsArray.size(), colorSettings.size());
                    for (int i = 0; i < n; i++) {
                        colorSettings.get(i).setColor(colorsArray.get(i).getAsInt());
                    }
                }
            }
            case GroupSetting group -> {
                JsonObject groupObject = element.getAsJsonObject();
                if (groupObject.has("state")) {
                    group.setValue(groupObject.get("state").getAsBoolean());
                }
                for (Setting subSetting : group.getSubSettings()) {
                    try {
                        deserializeSetting(subSetting, groupObject);
                    } catch (Exception ignored) {
                    }
                }
            }
            default -> {
            }
        }
    }
}
