package vorga.phazeclient.implement.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.implement.ItemPickerSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.feedback.LowHealthWarning;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.math.BigDecimal;

import static vorga.phazeclient.implement.config.ConfigScalars.text;

/** Wire versions shared by .Phaze, .profile and clipboard. Unversioned settings predate literal text. */
enum SettingMigrations {
    V1(1), V2(2);

    private static final String VERSION_KEY = "settingsVersion";
    private final BigDecimal number;

    SettingMigrations(int number) {
        this.number = BigDecimal.valueOf(number);
    }

    void mark(JsonObject document) {
        document.addProperty(VERSION_KEY, number);
    }

    static SettingMigrations forDocument(JsonObject document) {
        if (!document.has(VERSION_KEY)) return V1;
        String encoded = text(document.get(VERSION_KEY));
        final BigDecimal version;
        try {
            version = new BigDecimal(encoded);
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException("Malformed settings version", malformed);
        }
        for (SettingMigrations entry : values()) {
            if (version.compareTo(entry.number) == 0) return entry;
        }
        // A non-positive scale is already integral. Removing more zeros can underflow the scale.
        if (version.scale() <= 0 || version.stripTrailingZeros().scale() <= 0) {
            throw new UnsupportedVersion(encoded);
        }
        throw new IllegalArgumentException("Malformed settings version");
    }

    static final class UnsupportedVersion extends IllegalArgumentException {
        UnsupportedVersion(String version) {
            super("Unsupported settings version " + version);
        }
    }

    /** These migrations also apply to v2 documents written before the affected settings changed. */
    JsonObject settings(Module module, JsonObject source) {
        if (module instanceof Theme theme && source.has("Render Other Player Cosmetics")) {
            source = source.deepCopy();
            theme.migrateCosmeticVisibility(source);
        }
        if (module instanceof RectHudModule) source = HudBackgroundSettings.migrate(source);
        if (module instanceof LowHealthWarning) source = LowHealthWarning.migrateLegacySettings(source);
        return SettingAliases.migrate(module.getIdentifier(), source, this == V1);
    }

    Runnable textChange(TextSetting setting, String raw) {
        if (this == V1) {
            String decoded = raw.replace("%%", " ").replace("++", "/");
            return () -> setting.setSerializedText(decoded);
        }
        return () -> setting.setText(raw);
    }

    void restorePicker(ItemPickerSetting picker, boolean active, String id, String displayName, String matchName,
                       boolean enabled, int highlight) {
        if (this == V1) picker.setSerializedState(active, id, displayName, matchName, enabled, highlight);
        else picker.restoreState(active, id, displayName, matchName, enabled, highlight);
    }

    /** These names only shipped in top-level legacy settings. Nested groups can reuse the same IDs. */
    String selection(Module root, SelectSetting choice, JsonElement input) {
        String name = text(input);
        if (this != V1 || root == null || choice.hasDynamicValues() || choice.getList().contains(name)) return name;
        String key = choice.getConfigId();
        String owner = root.getIdentifier();
        if ("chunk_animator".equals(owner) && "Animation Type".equals(key) && "Fade".equalsIgnoreCase(name)) {
            return "Bottom";
        }
        if (!"Lunar Blue".equals(name)) return name;
        boolean palette = switch (owner) {
            case "themes" -> "Theme".equals(key);
            case "holyworld_helper" -> "Color Preset".equals(key);
            case "ft_helper" -> "circle_color_preset".equals(key) || "box_color_preset".equals(key);
            case "predictions" -> "Color Preset".equals(key) || "Entity Color Preset".equals(key);
            default -> root instanceof RectHudModule && "Background Preset".equals(key);
        };
        return palette && choice.getList().contains("Blue") ? "Blue" : name;
    }
}
