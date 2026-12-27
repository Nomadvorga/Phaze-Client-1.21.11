package vorga.phazeclient.implement.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Root-level aliases from shipped profiles, scoped to the module that owned each old key. */
final class SettingAliases {
    private SettingAliases() {}

    static JsonObject migrate(String moduleId, JsonObject source, boolean legacy) {
        if ("animations".equals(moduleId)) {
            // Preserve support for both historical names in both document versions.
            JsonObject result = alias(source, source, "Chat Smooth Scroll", "Message Animation");
            return alias(source, result, "Chat Scroll Speed", "Message Animation Speed");
        }
        if (!legacy) return source;
        return switch (moduleId) {
            case "auto_respawn" -> {
                // Only the last writer survived. Never coerce a command string into the toggle.
                JsonElement value = source.get("Command");
                if (value == null || value.isJsonNull()) yield source;
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
                    yield alias(source, source, "Command", "command_enabled");
                }
                if (value.isJsonPrimitive() && !value.getAsJsonPrimitive().isString()) yield source;
                yield alias(source, source, "Command", "command_text");
            }
            case "chunk_borders" -> alias(source, source, "Line Thickness",
                    "grid_thickness", "inner_thickness", "outer_thickness");
            case "ft_helper" -> {
                JsonElement theme = source.get("Theme Color");
                JsonObject result = theme != null && theme.isJsonPrimitive() && !theme.getAsJsonPrimitive().isBoolean()
                        ? source : alias(source, source, "Theme Color", "circle_theme_color", "box_theme_color");
                yield alias(source, result, "Color Preset", "circle_color_preset", "box_color_preset");
            }
            default -> source;
        };
    }

    /** Copy on first migration. Existing IDs, even explicit nulls, always win. */
    private static JsonObject alias(JsonObject source, JsonObject result, String oldKey, String... keys) {
        JsonElement value = source.get(oldKey);
        if (value == null) return result;
        for (String key : keys) {
            if (result.has(key)) continue;
            if (result == source) result = source.deepCopy();
            result.add(key, value);
        }
        return result;
    }
}
