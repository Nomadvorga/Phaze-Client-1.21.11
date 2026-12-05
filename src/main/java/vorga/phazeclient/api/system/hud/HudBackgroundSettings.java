package vorga.phazeclient.api.system.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Legacy profile conversion and the displayed-to-rendered corner-radius contract. */
public final class HudBackgroundSettings {
    private HudBackgroundSettings() {}

    public static float cornerRadius(float setting, float width, float height) {
        return Math.max(0, Math.min(setting * 0.5F, Math.min(width, height) * 0.5F));
    }

    public static JsonObject migrate(JsonObject source) {
        JsonElement preset = source.get("Background Preset");
        if (preset == null || !preset.isJsonPrimitive() || !preset.getAsJsonPrimitive().isString()
                || !"Gradient".equalsIgnoreCase(preset.getAsString())) return source;
        JsonObject result = source.deepCopy();
        JsonElement first = source.get("Gradient Start Color");
        result.addProperty("Background Preset", "Custom Color");
        result.addProperty("Custom Background Color", first != null && first.isJsonPrimitive()
                && first.getAsJsonPrimitive().isNumber() ? first.getAsInt() : 0xFF1B4965);
        result.remove("Gradient Start Color");
        result.remove("Gradient End Color");
        result.remove("Gradient Speed");
        result.remove("Gradient Direction");
        return result;
    }
}
