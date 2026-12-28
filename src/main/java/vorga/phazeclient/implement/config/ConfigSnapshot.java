package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.util.ArrayList;
import java.util.List;

/** Validate the complete .Phaze document before resetting modules or changing the active file. */
final class ConfigSnapshot {
    private ConfigSnapshot() {}

    static Runnable prepare(JsonObject document, List<Module> modules, MenuPreferences menu) {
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
            Theme theme = Theme.getInstance();
            String selected = serializer.selection(theme, theme.menuTheme, document.get("theme"));
            changes.add(() -> theme.menuTheme.restoreSelection(selected));
        }
        if (document.has("blurRadius")) {
            float radius = ConfigScalars.finite(document.get("blurRadius"));
            changes.add(() -> Theme.getInstance().blurRadius.restoreValue(radius));
        }
        changes.add(prepareMenu(document, menu));
        changes.addAll(states);
        return () -> changes.forEach(Runnable::run);
    }

    private static Runnable prepareMenu(JsonObject data, MenuPreferences menu) {
        double speed = data.has("menuPanoramaSpeed") ? ConfigScalars.finiteDouble(data.get("menuPanoramaSpeed")) : MenuPreferences.DEFAULT_PANORAMA_SPEED;
        int fps = integer(data, "menuGuiFpsLimit", MenuPreferences.DEFAULT_GUI_FPS_LIMIT);
        Float scale = data.has("menuGuiScale") ? ConfigScalars.finite(data.get("menuGuiScale")) : null;
        String preset = data.has("menuPanoramaPreset") ? ConfigScalars.text(data.get("menuPanoramaPreset")) : MenuPreferences.DEFAULT_PANORAMA_PRESET_ID;
        boolean customMenu = flag(data, "customMainMenuEnabled", MenuPreferences.DEFAULT_CUSTOM_MAIN_MENU_ENABLED);
        int version = integer(data, "menuPanoramaSpeedScaleVersion", 1);
        return () -> {
            if (version >= MenuPreferences.PANORAMA_SPEED_SCALE_VERSION) {
                // The module has already been restored. A missing duplicate must not erase its value.
                float saved = scale != null ? scale : Theme.getInstance().guiScale.getSerializedValue();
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
