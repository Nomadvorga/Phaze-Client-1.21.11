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
import vorga.phazeclient.implement.features.modules.other.LowHealthWarning;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** One wire format for nested .Phaze settings, flat .profile settings and module clipboard data. */
public enum SettingSerializer {
    LEGACY, CURRENT;

    private static final String VERSION_KEY = "settingsVersion";
    private static final int VERSION = 2;
    private static final Map<String, String> ALIASES = Map.of(
            "Message Animation", "Chat Smooth Scroll",
            "Message Animation Speed", "Chat Scroll Speed"
    );

    public static void markCurrent(JsonObject document) {
        document.addProperty(VERSION_KEY, VERSION);
    }

    public static SettingSerializer forDocument(JsonObject document) {
        if (!document.has(VERSION_KEY)) return LEGACY;
        return switch (document.get(VERSION_KEY).getAsInt()) {
            case 1 -> LEGACY;
            case VERSION -> CURRENT;
            default -> throw new IllegalArgumentException("Unsupported settings version");
        };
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
        Runnable settings = prepare(module, data);
        Boolean enabled = data.has("enabled") ? bool(data.get("enabled")) : null;
        Integer bind = data.has("bind") ? data.get("bind").getAsInt() : null;
        return () -> ConfigEffects.apply(() -> {
            settings.run();
            if (enabled != null && module.isShowEnable()) module.restoreStateSilent(enabled);
            if (bind != null) module.setKey(bind);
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
            case SelectSetting choice -> target.addProperty(key, choice.getSelected());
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
        List<Runnable> changes = new ArrayList<>();
        for (Setting setting : module.settings()) prepareSetting(setting, source, changes);
        return () -> changes.forEach(Runnable::run);
    }

    private void prepareSetting(Setting setting, JsonObject source, List<Runnable> changes) {
        if (!persisted(setting)) return;
        String key = setting.getConfigId();
        JsonElement value = source.get(key);
        if (value == null && this == LEGACY && !key.equals(setting.getRawName())) {
            value = source.get(setting.getRawName());
            // Older Auto Respawn files contain only the last writer under Command.
            if (value != null && value.isJsonPrimitive()) {
                if (setting instanceof BooleanSetting && !value.getAsJsonPrimitive().isBoolean()) return;
                if (setting instanceof TextSetting && !value.getAsJsonPrimitive().isString()) return;
            }
        }
        if (value == null && ALIASES.containsKey(key)) value = source.get(ALIASES.get(key));
        if (value == null || value.isJsonNull()) return;
        try {
            decode(setting, value, changes);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Invalid setting " + setting.getModuleContext() + "." + key, ex);
        }
    }

    private void decode(Setting setting, JsonElement value, List<Runnable> changes) {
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
                String raw = value.getAsString();
                if (this == LEGACY) {
                    String decoded = raw.replace("%%", " ").replace("++", "/");
                    changes.add(() -> text.setSerializedText(decoded));
                } else {
                    changes.add(() -> text.setText(raw));
                }
            }
            case BindSetting bind -> {
                int key = value.getAsInt();
                changes.add(() -> bind.setKey(key));
            }
            case ColorSetting color -> {
                int argb = value.getAsInt();
                changes.add(() -> color.setColor(argb));
            }
            case SelectSetting choice -> {
                String selected = value.getAsString();
                changes.add(() -> choice.setSelected(selected));
            }
            case MultiSelectSetting choices -> {
                List<String> selected = new ArrayList<>(Arrays.asList(value.getAsString().split(",")));
                selected.removeIf(s -> s.isEmpty() || !choices.getList().contains(s));
                changes.add(() -> choices.setSelected(selected));
            }
            case ItemPickerSetting picker -> changes.add(preparePicker(picker, value));
            case MultiColorSetting palette -> {
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                    int argb = value.getAsInt();
                    if (palette.getColor1() != null) changes.add(() -> palette.getColor1().setColor(argb));
                    return;
                }
                JsonObject values = value.getAsJsonObject();
                if (values.has("selectedColorIndex")) {
                    int index = values.get("selectedColorIndex").getAsInt();
                    changes.add(() -> palette.setSelectedColorIndex(index));
                }
                if (values.has("colors")) {
                    JsonArray colors = values.getAsJsonArray("colors");
                    List<ColorSetting> targets = palette.getAllColors();
                    for (int i = 0; i < Math.min(colors.size(), targets.size()); i++) {
                        decode(targets.get(i), colors.get(i), changes);
                    }
                }
            }
            case GroupSetting group -> {
                JsonObject values = value.getAsJsonObject();
                if (values.has("state")) {
                    boolean enabled = bool(values.get("state"));
                    changes.add(() -> group.setValue(enabled));
                }
                for (Setting child : group.getSubSettings()) prepareSetting(child, values, changes);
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
        String id = item.has("itemId") ? item.get("itemId").getAsString() : "";
        String displayName = item.has("displayName") ? item.get("displayName").getAsString() : "";
        String matchName = item.has("matchName") ? item.get("matchName").getAsString() : "";
        Boolean enabled = item.has("enabled") ? bool(item.get("enabled")) : null;
        Integer color = item.has("highlightColor") ? item.get("highlightColor").getAsInt() : null;
        boolean active = item.has("active") ? bool(item.get("active")) : !id.isBlank();
        return () -> {
            boolean state = enabled != null ? enabled : picker.isEnabled();
            int highlight = color != null ? color : picker.getHighlightColor();
            if (this == LEGACY) picker.setSerializedState(active, id, displayName, matchName, state, highlight);
            else picker.restoreState(active, id, displayName, matchName, state, highlight);
        };
    }

    static boolean bool(JsonElement value) {
        String text = value.getAsString();
        if ("true".equalsIgnoreCase(text)) return true;
        if ("false".equalsIgnoreCase(text)) return false;
        throw new IllegalArgumentException("Expected true or false");
    }

    static float finite(JsonElement value) {
        float number = value.getAsFloat();
        if (!Float.isFinite(number)) throw new IllegalArgumentException("Expected a finite number");
        return number;
    }
}
