package vorga.phazeclient.implement.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.api.feature.module.setting.implement.*;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;
import vorga.phazeclient.implement.features.modules.client.Theme;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.feedback.LowHealthWarning;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static vorga.phazeclient.implement.config.ConfigScalars.*;

/** One wire format for nested .Phaze settings, flat .profile settings and module clipboard data. */
public enum SettingSerializer {
    LEGACY, CURRENT;

    private static final String VERSION_KEY = "settingsVersion";
    private static final int VERSION = 2;

    public static void markCurrent(JsonObject document) {
        document.addProperty(VERSION_KEY, VERSION);
    }

    public static SettingSerializer forDocument(JsonObject document) {
        if (!document.has(VERSION_KEY)) return LEGACY;
        String encoded = text(document.get(VERSION_KEY));
        final BigDecimal version;
        try {
            version = new BigDecimal(encoded);
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException("Malformed settings version", malformed);
        }
        if (version.compareTo(BigDecimal.ONE) == 0) return LEGACY;
        if (version.compareTo(BigDecimal.valueOf(VERSION)) == 0) return CURRENT;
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

    public static void write(Module module, JsonObject target) {
        for (Setting setting : module.settings()) writeSetting(setting, target);
    }

    /** .profile files and module clipboard entries store settings alongside enabled and bind. */
    public static JsonObject writeFlat(Module module) {
        JsonObject data = new JsonObject();
        data.addProperty("enabled", module.isState());
        data.addProperty("bind", module.getKey());
        write(module, data);
        return data;
    }

    public Runnable prepareFlat(Module module, JsonObject data) {
        return prepareFlat(module, data, true);
    }

    /** Clipboard pastes are user actions. Unlike legacy initialization they must run the module lifecycle. */
    public Runnable preparePaste(Module module, JsonObject data) {
        Runnable apply = prepareFlat(module, data, false);
        return () -> module.batchStateChanges(() -> ConfigEffects.apply(() -> {
            Runnable rollback = CURRENT.prepareFlat(module, writeFlat(module), false);
            try {
                apply.run();
            } catch (RuntimeException failure) {
                try {
                    rollback.run();
                } catch (RuntimeException undo) {
                    failure.addSuppressed(undo);
                }
                throw failure;
            }
        }));
    }

    private Runnable prepareFlat(Module module, JsonObject data, boolean silent) {
        Runnable settings = prepare(module, data);
        Boolean enabled = data.has("enabled") ? bool(data.get("enabled")) : null;
        Integer bind = data.has("bind") ? integer(data.get("bind")) : null;
        return () -> ConfigEffects.apply(() -> {
            settings.run();
            if (bind != null) module.setKey(bind);
            if (enabled != null && module.isShowEnable() && module.isState() != enabled) {
                if (silent) module.restoreStateSilent(enabled);
                else module.restoreState(enabled);
            }
        });
    }

    private static boolean persisted(Setting setting) {
        return setting.isSaveToConfig() && !(setting instanceof ButtonSetting);
    }

    private static void writeSetting(Setting setting, JsonObject target) {
        if (!persisted(setting)) return;
        String key = setting.getConfigId();
        if (target.has(key)) {
            throw new IllegalStateException("Duplicate setting ID in " + setting.getModuleContext() + ": " + key);
        }
        switch (setting) {
            case BooleanSetting flag -> target.addProperty(key, flag.isValue());
            case ValueSetting slider -> target.addProperty(key, slider.getValue());
            case TextSetting text -> target.addProperty(key, text.getText());
            case BindSetting bind -> target.addProperty(key, bind.getKey());
            case ColorSetting color -> target.addProperty(key, color.getColor());
            case SelectSetting choice -> target.addProperty(key, choice.getSerializedSelection());
            case MultiSelectSetting choices -> target.addProperty(key, choices.getSelected() == null
                    ? "" : String.join(",", choices.getSelected()));
            case ItemPickerSetting picker -> {
                if (picker.isCustomPicker() && !picker.isActive()) {
                    target.addProperty(key, false);
                    return;
                }
                JsonObject item = new JsonObject();
                item.addProperty("active", picker.isActive());
                item.addProperty("enabled", picker.isEnabled());
                item.addProperty("highlightColor", picker.getHighlightColor());
                item.addProperty("itemId", picker.getItemId());
                item.addProperty("displayName", picker.getDisplayName());
                item.addProperty("matchName", picker.getMatchName());
                target.add(key, item);
            }
            case MultiColorSetting palette -> {
                JsonObject values = new JsonObject();
                values.addProperty("selectedColorIndex", palette.getSelectedColorIndex());
                JsonArray colors = new JsonArray();
                for (ColorSetting color : palette.getAllColors()) colors.add(color.getColor());
                values.add("colors", colors);
                target.add(key, values);
            }
            case GroupSetting group -> {
                JsonObject values = new JsonObject();
                values.addProperty("state", group.isValue());
                for (Setting child : group.getSubSettings()) writeSetting(child, values);
                target.add(key, values);
            }
            default -> throw new IllegalArgumentException("Unsupported setting type " + setting.getClass());
        }
    }

    /** Parse first. No setting changes, callbacks or partial clipboard pastes on a malformed value. */
    public Runnable prepare(Module module, JsonObject source) {
        if (module instanceof Theme theme) theme.migrateCosmeticVisibility(source);
        if (module instanceof RectHudModule) source = HudBackgroundSettings.migrate(source);
        if (module instanceof LowHealthWarning) source = LowHealthWarning.migrateLegacySettings(source);
        source = SettingAliases.migrate(module.getIdentifier(), source, this == LEGACY);
        List<Runnable> changes = new ArrayList<>();
        for (Setting setting : module.settings()) prepareSetting(module, setting, source, changes);
        return () -> changes.forEach(Runnable::run);
    }

    private void prepareSetting(Module root, Setting setting, JsonObject source, List<Runnable> changes) {
        if (!persisted(setting)) return;
        String key = setting.getConfigId();
        JsonElement value = source.get(key);
        if (value == null || value.isJsonNull()) return;
        try {
            decode(root, setting, value, changes);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Invalid setting " + setting.getModuleContext() + "." + key, ex);
        }
    }

    /** These names only shipped in top-level legacy settings. Nested groups can reuse the same IDs. */
    String selection(Module root, SelectSetting choice, JsonElement input) {
        String name = text(input);
        if (this != LEGACY || root == null || choice.hasDynamicValues() || choice.getList().contains(name)) return name;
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

    private void decode(Module root, Setting setting, JsonElement value, List<Runnable> changes) {
        switch (setting) {
            case BooleanSetting flag -> {
                boolean enabled = bool(value);
                changes.add(() -> flag.setValue(enabled));
            }
            case ValueSetting slider -> {
                float number = finite(value);
                changes.add(() -> slider.setValue(number));
            }
            case TextSetting text -> {
                String raw = ConfigScalars.text(value);
                if (this == LEGACY) {
                    String decoded = raw.replace("%%", " ").replace("++", "/");
                    changes.add(() -> text.setSerializedText(decoded));
                } else {
                    changes.add(() -> text.setText(raw));
                }
            }
            case BindSetting bind -> {
                int key = integer(value);
                changes.add(() -> bind.setKey(key));
            }
            case ColorSetting color -> {
                int bits = argb(value);
                changes.add(() -> color.setColor(bits));
            }
            case SelectSetting choice -> {
                String selected = selection(root, choice, value);
                changes.add(() -> choice.restoreSelection(selected));
            }
            case MultiSelectSetting choices -> {
                List<String> selected = new ArrayList<>(Arrays.asList(text(value).split(",")));
                selected.removeIf(s -> s.isEmpty() || !choices.getList().contains(s));
                changes.add(() -> choices.setSelected(selected));
            }
            case ItemPickerSetting picker -> changes.add(preparePicker(picker, value));
            case MultiColorSetting palette -> {
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                    int bits = argb(value);
                    if (palette.getColor1() != null) changes.add(() -> palette.getColor1().setColor(bits));
                    return;
                }
                JsonObject values = value.getAsJsonObject();
                if (values.has("selectedColorIndex")) {
                    int index = integer(values.get("selectedColorIndex"));
                    palette.validateIndex(index);
                    changes.add(() -> palette.setSelectedColorIndex(index));
                }
                if (values.has("colors")) {
                    JsonArray colors = values.getAsJsonArray("colors");
                    List<ColorSetting> targets = palette.getAllColors();
                    for (int i = 0; i < Math.min(colors.size(), targets.size()); i++) {
                        decode(null, targets.get(i), colors.get(i), changes);
                    }
                }
            }
            case GroupSetting group -> {
                JsonObject values = value.getAsJsonObject();
                if (values.has("state")) {
                    boolean enabled = bool(values.get("state"));
                    changes.add(() -> group.setValue(enabled));
                }
                for (Setting child : group.getSubSettings()) prepareSetting(null, child, values, changes);
            }
            default -> throw new IllegalArgumentException("Unsupported setting type " + setting.getClass());
        }
    }

    private Runnable preparePicker(ItemPickerSetting picker, JsonElement value) {
        if (value.isJsonPrimitive()) {
            boolean enabled = bool(value);
            return () -> {
                if (!enabled && picker.isCustomPicker()) picker.reset();
                else picker.setEnabled(enabled);
            };
        }
        JsonObject item = value.getAsJsonObject();
        String id = item.has("itemId") ? text(item.get("itemId")) : "";
        String displayName = item.has("displayName") ? text(item.get("displayName")) : "";
        String matchName = item.has("matchName") ? text(item.get("matchName")) : "";
        Boolean enabled = item.has("enabled") ? bool(item.get("enabled")) : null;
        Integer color = item.has("highlightColor") ? argb(item.get("highlightColor")) : null;
        boolean active = item.has("active") ? bool(item.get("active")) : !id.isBlank();
        return () -> {
            boolean state = enabled != null ? enabled : picker.isEnabled();
            int highlight = color != null ? color : picker.getHighlightColor();
            if (this == LEGACY) picker.setSerializedState(active, id, displayName, matchName, state, highlight);
            else picker.restoreState(active, id, displayName, matchName, state, highlight);
        };
    }
}
