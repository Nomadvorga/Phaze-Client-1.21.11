package vorga.phazeclient.implement.features.modules.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import vorga.phazeclient.implement.menu.MenuPalettes;

public final class HudBackgroundMigration {
    private HudBackgroundMigration() {}

    public static JsonObject migrate(RectHudModule hud, JsonObject source, boolean legacy) {
        JsonElement selection = source.get("Background Preset");
        if (source.has("Background Color") || selection == null || !selection.isJsonPrimitive()
                || !selection.getAsJsonPrimitive().isString()) return source;
        String preset = selection.getAsString();
        if (legacy && "Lunar Blue".equals(preset)) preset = "Blue";
        JsonObject result = source.deepCopy();
        result.addProperty("Background Color", resolve(hud, source, preset));
        result.remove("Background Preset");
        result.remove("Custom Background Color");
        result.remove("Color Brightness");
        result.remove("Background Opacity");
        result.remove("Gradient Start Color");
        result.remove("Gradient End Color");
        result.remove("Gradient Speed");
        result.remove("Gradient Direction");
        return result;
    }

    private static int resolve(RectHudModule hud, JsonObject source, String preset) {
        int defaultOpacity = hud instanceof ArmorHud ? 30 : hud instanceof AudioSubtitlesHud ? 80
                : hud instanceof NametagHud ? 100 : 50;
        float opacity = Math.clamp(number(source, "Background Opacity", defaultOpacity).floatValue(), 0f, 100f) / 100f;
        int color;
        if ("Gradient".equalsIgnoreCase(preset)) {
            color = number(source, "Gradient Start Color", 0xFF1B4965).intValue();
        } else if ("Custom Color".equalsIgnoreCase(preset)) {
            color = number(source, "Custom Background Color", hud instanceof AudioSubtitlesHud ? 0xFF000000 : 0xFF203447).intValue();
        } else if ("Vanilla".equalsIgnoreCase(preset)) {
            if (!(hud instanceof NametagHud)) return hud instanceof ScoreboardHud ? 0x50000000 : 0x6F000000;
            return Math.round(255f * 0.25f * opacity) << 24;
        } else {
            var palette = MenuPalettes.byName(preset);
            if (!palette.name().equals(preset)) return hud.backgroundColor.getDefaultColor();
            float brightness = Math.clamp(number(source, "Color Brightness", 100).floatValue(), 0f, 200f) / 100f;
            int tint = palette.chipActive();
            color = 0xFF000000 | channel(tint >>> 16, brightness) << 16
                    | channel(tint >>> 8, brightness) << 8 | channel(tint, brightness);
        }
        int alpha = Math.round((color >>> 24) * opacity);
        if (hud instanceof NametagHud) alpha = Math.round(alpha * 0.25f);
        return (alpha << 24) | (color & 0xFFFFFF);
    }

    private static Number number(JsonObject source, String key, int fallback) {
        JsonElement value = source.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsNumber() : fallback;
    }

    private static int channel(int color, float brightness) {
        return Math.min(255, Math.round((color & 255) * brightness));
    }
}
