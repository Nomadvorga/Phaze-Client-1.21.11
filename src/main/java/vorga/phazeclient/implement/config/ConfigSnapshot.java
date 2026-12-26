package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.menu.MenuUiSettings;

import java.util.ArrayList;
import java.util.List;

/** Validate the complete .Phaze document before resetting modules or changing the active file. */
final class ConfigSnapshot {
    private ConfigSnapshot() {}

    static Runnable prepare(JsonObject document, List<Module> modules) {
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
                int key = data.get("key").getAsInt();
                changes.add(() -> module.setKey(key));
            }
            if (data.has("settings")) changes.add(serializer.prepare(module, data.getAsJsonObject("settings")));
            if (module instanceof RectHudModule hud) changes.add(HudConfig.prepare(hud, data, screenWidth, screenHeight));
        }
        if (document.has("theme")) {
            String theme = document.get("theme").getAsString();
            changes.add(() -> Theme.getInstance().menuTheme.setSelected(theme));
        }
        if (document.has("blurRadius")) {
            float radius = SettingSerializer.finite(document.get("blurRadius"));
            changes.add(() -> Theme.getInstance().blurRadius.setValue(radius));
        }
        changes.add(prepareMenu(document));
        changes.addAll(states);
        return () -> changes.forEach(Runnable::run);
    }

    private static Runnable prepareMenu(JsonObject data) {
        double speed = data.has("menuPanoramaSpeed") ? data.get("menuPanoramaSpeed").getAsDouble() : MenuUiSettings.DEFAULT_PANORAMA_SPEED;
        if (!Double.isFinite(speed)) throw new IllegalArgumentException("Invalid panorama speed");
        int fps = integer(data, "menuGuiFpsLimit", MenuUiSettings.DEFAULT_GUI_FPS_LIMIT);
        float scale = data.has("menuGuiScale") ? SettingSerializer.finite(data.get("menuGuiScale")) : MenuUiSettings.DEFAULT_GUI_SCALE;
        String preset = data.has("menuPanoramaPreset") ? data.get("menuPanoramaPreset").getAsString() : MenuUiSettings.DEFAULT_PANORAMA_PRESET_ID;
        boolean customMenu = flag(data, "customMainMenuEnabled", MenuUiSettings.DEFAULT_CUSTOM_MAIN_MENU_ENABLED);
        int version = integer(data, "menuPanoramaSpeedScaleVersion", 1);
        return () -> {
            MenuUiSettings menu = MenuUiSettings.getInstance();
            if (version >= MenuUiSettings.PANORAMA_SPEED_SCALE_VERSION) menu.applyConfig(speed, fps, scale, preset, customMenu);
            else if (version == 2) menu.applyLegacyScaleV2Config(speed, fps, preset, customMenu);
            else menu.applyLegacyScaleV1Config(speed, fps, preset, customMenu);
        };
    }

    private static boolean flag(JsonObject data, String key, boolean fallback) {
        return data.has(key) ? SettingSerializer.bool(data.get(key)) : fallback;
    }

    private static int integer(JsonObject data, String key, int fallback) {
        return data.has(key) ? data.get(key).getAsInt() : fallback;
    }
}
