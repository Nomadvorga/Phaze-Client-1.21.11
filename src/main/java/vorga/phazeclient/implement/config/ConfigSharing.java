package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.Module;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Applies only at the share/clipboard boundary. Use persisted IDs even for currently unregistered modules. */
public final class ConfigSharing {
    private static final Map<String, Set<String>> LOCAL = Map.of(
            "discord_rpc", Set.of("Show Server Name", "Show World Name", "Show Coordinates"),
            "translator", Set.of("Provider", "Apify Actor", "Apify Token"));

    private ConfigSharing() {}

    static void filterDocument(JsonObject document) {
        JsonObject modules = document.getAsJsonObject("modules");
        LOCAL.forEach((name, keys) -> {
            JsonObject data = modules.getAsJsonObject(name);
            if (data == null) return;
            data.remove("enabled");
            data.remove("key");
            if (data.has("settings")) keys.forEach(data.getAsJsonObject("settings")::remove);
        });
    }

    public static JsonObject filterClipboard(Module module, JsonObject data) {
        Set<String> keys = LOCAL.get(module.getName());
        if (keys != null) {
            data.remove("enabled");
            data.remove("bind");
            keys.forEach(data::remove);
        }
        return data;
    }

    /** Preserve consent even if the sender omitted the whole module. Never decode local text as legacy escapes. */
    static void prepareImport(JsonObject document, List<Module> modules) {
        filterDocument(document);
        JsonObject values = document.getAsJsonObject("modules");
        for (Module module : modules) {
            String name = module.getName();
            if (!LOCAL.containsKey(name)) continue;
            JsonObject data = values.getAsJsonObject(name);
            if (data == null) values.add(name, data = new JsonObject());
            data.addProperty("enabled", module.isState());
            data.addProperty("key", module.getKey());
            if (name.equals("discord_rpc")) {
                JsonObject local = new JsonObject();
                SettingSerializer.write(module, local);
                JsonObject settings = data.getAsJsonObject("settings");
                if (settings == null) data.add("settings", settings = new JsonObject());
                for (String key : LOCAL.get(name)) if (local.has(key)) settings.add(key, local.get(key));
            }
        }
    }

    static boolean keepOnImport(Module module, String key) {
        Set<String> keys = LOCAL.get(module.getName());
        return keys != null && keys.contains(key);
    }
}
