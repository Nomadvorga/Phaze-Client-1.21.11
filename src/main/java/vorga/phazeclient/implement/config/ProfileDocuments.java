package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;

import java.util.List;

/** Overlay known values on the verified destination only. Never mutate the live rollback snapshot. */
final class ProfileDocuments {
    private ProfileDocuments() {}

    static JsonObject merge(JsonObject base, JsonObject snapshot) {
        if (base == null) return snapshot;
        if (base.has("imported") && base.get("imported").isJsonPrimitive() && base.get("imported").getAsBoolean()) {
            base.addProperty("imported", true);
        } else {
            base.remove("imported");
        }
        base.remove("screen_w");
        base.remove("screen_h");
        return mergeModules(base, snapshot, false);
    }

    static JsonObject mergeFlat(JsonObject base, JsonObject snapshot) {
        if (base == null) return snapshot;
        if (!base.has("modules")) {
            // The oldest files used the root itself as the module map. Keep scalar metadata at the root.
            JsonObject wrapped = new JsonObject();
            JsonObject modules = new JsonObject();
            for (var entry : base.entrySet()) {
                (entry.getValue().isJsonObject() ? modules : wrapped).add(entry.getKey(), entry.getValue());
            }
            wrapped.add("modules", modules);
            base = wrapped;
        }
        return mergeModules(base, snapshot, true);
    }

    private static JsonObject mergeModules(JsonObject base, JsonObject snapshot, boolean flat) {
        JsonObject modules = base.getAsJsonObject("modules");
        modules.remove("hudoptimizer");
        for (var entry : snapshot.getAsJsonObject("modules").entrySet()) {
            var value = modules.get(entry.getKey());
            if (value == null || !value.isJsonObject()) continue;
            JsonObject old = value.getAsJsonObject();
            if (entry.getValue().getAsJsonObject().has("hud_scale")) old.remove("hud_auto_position");
            JsonObject settings = flat ? old : old.getAsJsonObject("settings");
            if (settings == null) continue;
            // Retired values must not trigger their migration again on the next load.
            switch (entry.getKey()) {
                case "low_health_warning" -> settings.remove("Intensity");
                case "bossbar_tweaker" -> settings.keySet().removeAll(List.of("Scale", "Y Offset", "Hide Bossbar"));
                case "discord_rpc" -> settings.remove("Hide In Menus");
                case "color_correction" -> settings.keySet().removeAll(
                        List.of("Blocks", "Fluids", "Sky", "Clouds", "Players", "Entities"));
            }
        }
        overlay(base, snapshot);
        return base;
    }

    private static void overlay(JsonObject target, JsonObject updates) {
        for (var entry : updates.entrySet()) {
            var previous = target.get(entry.getKey());
            var value = entry.getValue();
            if (previous != null && previous.isJsonObject() && value.isJsonObject()) {
                overlay(previous.getAsJsonObject(), value.getAsJsonObject());
            } else if ("colors".equals(entry.getKey()) && previous != null && previous.isJsonArray()
                    && value.isJsonArray() && previous.getAsJsonArray().size() > value.getAsJsonArray().size()) {
                // Palette slots beyond this client's fixed set are ignored on load and remain local.
                var colors = value.getAsJsonArray();
                for (int i = 0; i < colors.size(); i++) previous.getAsJsonArray().set(i, colors.get(i));
            } else {
                target.add(entry.getKey(), value);
            }
        }
    }
}
