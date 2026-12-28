package vorga.phazeclient.implement.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.ButtonSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiColorSetting;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.feedback.LowHealthWarning;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.util.ArrayList;
import java.util.List;

/** Validate the complete .Phaze document before resetting modules or changing the active file. */
final class ConfigSnapshot {
    private ConfigSnapshot() {}

    /** A disk profile can contain private extensions. Validate it without applying it, then copy only known fields.
     * ProfileTransfer still removes registered local settings just as it does for the active profile. */
    static JsonObject forShare(JsonObject document, List<Module> modules, MenuPreferences menu, Theme theme) {
        prepare(document, modules, menu, theme);
        boolean legacy = SettingSerializer.forDocument(document) == SettingSerializer.LEGACY;
        JsonObject result = scalars(document, "settingsVersion", "theme", "blurRadius", "screen_w", "screen_h",
                "menuPanoramaSpeed", "menuGuiFpsLimit", "menuGuiScale", "menuPanoramaPreset",
                "customMainMenuEnabled", "menuPanoramaSpeedScaleVersion");
        JsonObject values = document.getAsJsonObject("modules");
        JsonObject shared = new JsonObject();
        for (Module module : modules) {
            JsonObject data = values.getAsJsonObject(module.getName());
            if (data == null) continue;
            if (module instanceof BossBarHud) data = BossBarHud.migrateLegacyData(data);
            JsonObject copy = module instanceof RectHudModule
                    ? scalars(data, "enabled", "key", "hud_x_ratio", "hud_y_ratio", "hud_x", "hud_y", "hud_ref_w",
                            "hud_ref_h", "hud_layout_w", "hud_layout_h", "hud_scale", "hud_auto_position")
                    : scalars(data, "enabled", "key");
            if (data.has("settings")) {
                JsonObject settings = data.getAsJsonObject("settings");
                if (module instanceof RectHudModule) settings = HudBackgroundSettings.migrate(settings);
                if (module instanceof LowHealthWarning) settings = LowHealthWarning.migrateLegacySettings(settings);
                settings = SettingAliases.migrate(module.getIdentifier(), settings, legacy);
                copy.add("settings", portableSettings(settings, module.settings()));
            }
            shared.add(module.getName(), copy);
        }
        result.add("modules", shared);
        return result;
    }

    private static JsonObject portableSettings(JsonObject source, List<Setting> settings) {
        JsonObject result = new JsonObject();
        for (Setting setting : settings) {
            if (!setting.isSaveToConfig() || setting instanceof ButtonSetting) continue;
            String key = setting.getConfigId();
            var value = source.get(key);
            if (value == null || value.isJsonNull()) continue;
            if (value.isJsonPrimitive()) {
                result.add(key, value);
            } else if (setting instanceof GroupSetting group) {
                JsonObject nested = value.getAsJsonObject();
                JsonObject copy = portableSettings(nested, group.getSubSettings());
                if (nested.has("state")) copy.add("state", nested.get("state"));
                result.add(key, copy);
            } else if (setting instanceof ItemPickerSetting) {
                result.add(key, scalars(value.getAsJsonObject(), "active", "enabled", "highlightColor", "itemId",
                        "displayName", "matchName"));
            } else if (setting instanceof MultiColorSetting palette) {
                JsonObject copy = scalars(value.getAsJsonObject(), "selectedColorIndex");
                JsonArray colors = value.getAsJsonObject().getAsJsonArray("colors");
                if (colors != null) {
                    JsonArray known = new JsonArray();
                    int count = Math.min(colors.size(), palette.getAllColors().size());
                    for (int i = 0; i < count; i++) known.add(colors.get(i));
                    copy.add("colors", known);
                }
                result.add(key, copy);
            }
        }
        return result;
    }

    private static JsonObject scalars(JsonObject source, String... keys) {
        JsonObject result = new JsonObject();
        for (String key : keys) {
            var value = source.get(key);
            if (value != null && value.isJsonPrimitive()) result.add(key, value);
        }
        return result;
    }

    static Runnable prepare(JsonObject document, List<Module> modules, MenuPreferences menu, Theme theme) {
        if (!document.has("modules") || !document.get("modules").isJsonObject()) {
            throw new IllegalArgumentException("Missing modules object");
        }
        SettingSerializer serializer = SettingSerializer.forDocument(document);
        int screenWidth = integer(document, "screen_w", -1);
        int screenHeight = integer(document, "screen_h", -1);
        JsonObject values = document.getAsJsonObject("modules");
        List<Runnable> changes = new ArrayList<>();
        List<Runnable> states = new ArrayList<>();
        for (Module module : modules) {
            JsonObject data = values.getAsJsonObject(module.getName());
            boolean enabled = data != null && module.isShowEnable()
                    ? flag(data, "enabled", module.isEnabledByDefault()) : module.isEnabledByDefault();
            states.add(() -> {
                if (module.isState() != enabled) module.restoreState(enabled);
            });
            if (data == null) continue;
            if (module instanceof BossBarHud) data = BossBarHud.migrateLegacyData(data);
            if (data.has("key")) {
                int key = ConfigScalars.integer(data.get("key"));
                changes.add(() -> module.setKey(key));
            }
            if (data.has("settings")) changes.add(serializer.prepare(module, data.getAsJsonObject("settings")));
            if (module instanceof RectHudModule hud) changes.add(HudConfig.prepare(hud, data, screenWidth, screenHeight));
        }
        if (document.has("theme")) {
            String selected = serializer.selection(theme, theme.menuTheme, document.get("theme"));
            changes.add(() -> theme.menuTheme.restoreSelection(selected));
        }
        if (document.has("blurRadius")) {
            float radius = ConfigScalars.finite(document.get("blurRadius"));
            changes.add(() -> theme.blurRadius.restoreValue(radius));
        }
        changes.add(prepareMenu(document, menu, theme));
        changes.addAll(states);
        return () -> changes.forEach(Runnable::run);
    }

    private static Runnable prepareMenu(JsonObject data, MenuPreferences menu, Theme theme) {
        double speed = data.has("menuPanoramaSpeed") ? ConfigScalars.finiteDouble(data.get("menuPanoramaSpeed")) : MenuPreferences.DEFAULT_PANORAMA_SPEED;
        int fps = integer(data, "menuGuiFpsLimit", MenuPreferences.DEFAULT_GUI_FPS_LIMIT);
        Float scale = data.has("menuGuiScale") ? ConfigScalars.finite(data.get("menuGuiScale")) : null;
        String preset = data.has("menuPanoramaPreset") ? ConfigScalars.text(data.get("menuPanoramaPreset")) : MenuPreferences.DEFAULT_PANORAMA_PRESET_ID;
        boolean customMenu = flag(data, "customMainMenuEnabled", MenuPreferences.DEFAULT_CUSTOM_MAIN_MENU_ENABLED);
        int version = integer(data, "menuPanoramaSpeedScaleVersion", 1);
        return () -> {
            if (version >= MenuPreferences.PANORAMA_SPEED_SCALE_VERSION) {
                // The module has already been restored. A missing duplicate must not erase its value.
                float saved = scale != null ? scale : theme.guiScale.getSerializedValue();
                menu.applyConfig(speed, fps, saved, preset, customMenu);
            } else if (version == 2) menu.applyLegacyScaleV2Config(speed, fps, preset, customMenu);
            else menu.applyLegacyScaleV1Config(speed, fps, preset, customMenu);
        };
    }

    private static boolean flag(JsonObject data, String key, boolean fallback) {
        return data.has(key) ? ConfigScalars.bool(data.get(key)) : fallback;
    }

    private static int integer(JsonObject data, String key, int fallback) {
        return data.has(key) ? ConfigScalars.integer(data.get(key)) : fallback;
    }
}
