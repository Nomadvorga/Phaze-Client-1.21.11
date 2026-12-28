package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static vorga.phazeclient.implement.config.JsonFiles.backup;

/** Filesystem boundary. No module, menu or client state may cross onto the I/O thread. */
final class ProfileStorage {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileStorage.class);
    private final File configsDir;
    private final Path marker;

    ProfileStorage(File minecraftDir) {
        File configDir = new File(minecraftDir, "Phaze");
        configsDir = new File(configDir, "configs");
        marker = configDir.toPath().resolve("files/current_config.json");
    }

    File directory() {
        return configsDir;
    }

    Path marker() {
        return marker;
    }

    record Startup(String name, ProfileFiles files) {}

    Startup readStartup() {
        String name = activeName();
        ProfileFiles files = ProfileFiles.forLoad(getConfigFile(name).toPath());
        // Existing profiles need no directory creation on the startup critical path.
        // The marker writer creates its own parent if a marker is missing.
        if (files.missing()) ensureDirectories();
        return new Startup(name, files);
    }

    String initialize() {
        ensureDirectories();
        return activeName();
    }

    private void ensureDirectories() {
        try {
            Files.createDirectories(configsDir.toPath());
            Files.createDirectories(marker.getParent());
        } catch (IOException ex) {
            LOG.error("Could not initialize {}", configsDir.getParent(), ex);
        }
    }

    private String activeName() {
        String name = readActiveName(marker);
        if (name == null) name = readActiveName(backup(marker));
        return name != null ? name : "default";
    }

    static boolean validName(String name) {
        return name != null && !name.isBlank()
                && name.chars().noneMatch(c -> c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0);
    }

    private static String readActiveName(Path path) {
        JsonObject json = JsonFiles.read(path);
        if (json == null) return null;
        var value = json.get("current_config");
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                && validName(value.getAsString())) return value.getAsString();
        LOG.warn("Invalid active config name in {}", path);
        return null;
    }

    boolean saveActiveName(String name) {
        return saveActiveName(marker, name);
    }

    record Recovery(String name, boolean markerSaved) {}

    Recovery createRecovery(File failed, JsonObject snapshot) {
        String name = nextNewConfigName("recovered-", failed);
        if (name == null || !JsonFiles.createProfile(getConfigFile(name).toPath(), snapshot)) return null;
        // If just the marker failed, retry on this same profile instead of allocating another one.
        return new Recovery(name, saveActiveName(name));
    }

    static boolean saveActiveName(Path marker, String name) {
        String previous = readActiveName(marker);
        if (name.equals(previous)) return true;
        return writeActiveName(marker, name, previous != null);
    }

    private static boolean writeActiveName(Path marker, String name, boolean rotateBackup) {
        JsonObject json = new JsonObject();
        json.addProperty("current_config", name);
        return JsonFiles.write(marker, json, rotateBackup);
    }

    File getConfigFile(String configName) {
        if (!validName(configName)) throw new IllegalArgumentException("Invalid config name");
        return new File(configsDir, configName + ".Phaze");
    }

    Path displaySource(String name) {
        return ProfileFiles.displaySource(getConfigFile(name).toPath());
    }

    boolean nameAvailable(String name, File active) {
        File file = getConfigFile(name);
        return !file.equals(active) && ProfileFiles.vacant(file.toPath());
    }

    String pickImportName(String preferredName, File active) {
        if (preferredName != null) {
            String sanitised = preferredName.trim();
            if (!sanitised.isEmpty()
                    && sanitised.matches("[A-Za-z0-9_\\-]{1,32}")
                    && nameAvailable(sanitised, active)) {
                return sanitised;
            }
            if (sanitised.matches("[A-Za-z0-9_\\-]{1,30}")) {
                for (int i = 2; i < 1000; i++) {
                    String candidate = sanitised + "_" + i;
                    if (nameAvailable(candidate, active)) {
                        return candidate;
                    }
                }
            }
        }
        return nextImportedName(active);
    }

    private String nextImportedName(File active) {
        for (int i = 1; i < 1000; i++) {
            String candidate = i == 1 ? "imported" : "imported_" + i;
            if (nameAvailable(candidate, active)) {
                return candidate;
            }
        }
        return "imported_" + System.currentTimeMillis();
    }

    String[] listConfigNames() {
        File[] files = configsDir.listFiles((dir, name) -> name.endsWith(".Phaze")
                || name.endsWith(".Phaze.bak") || name.endsWith(".Phaze.tmp") || name.endsWith(".Phaze.bak.tmp"));

        Set<String> uniqueNames = new LinkedHashSet<>();
        uniqueNames.add("default");
        if (files != null) {
            for (File file : files) {
                String name = file.getName().substring(0, file.getName().lastIndexOf(".Phaze"));
                if (validName(name) && file.isFile()) uniqueNames.add(name);
            }
        }

        String[] configs = uniqueNames.toArray(new String[0]);
        Arrays.sort(configs, CONFIG_LIST_ORDER);
        return configs;
    }

    private static final Comparator<String> CONFIG_LIST_ORDER = (a, b) -> {
        int aRank = pinnedRank(a);
        int bRank = pinnedRank(b);
        if (aRank != bRank) return Integer.compare(aRank, bRank);
        return a.compareToIgnoreCase(b);
    };

    private static int pinnedRank(String name) {
        if ("default".equalsIgnoreCase(name)) return 0;
        if ("autosave".equalsIgnoreCase(name)) return 1;
        return 2;
    }

    private static boolean isImported(JsonObject config) {
        return config != null && config.has("imported") && config.get("imported").isJsonPrimitive()
                && config.get("imported").getAsBoolean();
    }

    // No manager lock or Minecraft state on the writer thread. Explicit profile actions can safely join it.
    static boolean publishSnapshot(Path path, JsonObject snapshot, boolean recovered) {
        // Recheck on the writer as the files may have been replaced since the last load.
        ProfileFiles files = ProfileFiles.read(path);
        if (files.protectedFile() || (files.missing() && !ProfileFiles.vacant(path))) return false;
        JsonObject existing = recovered ? null : files.primary().document();
        JsonObject base = existing != null ? existing : files.backup().document();
        return JsonFiles.writeProfile(path, mergeProfile(base, snapshot), existing != null);
    }

    /** Only the verified destination generation owns extensions. The live snapshot also serves as rollback data. */
    private static JsonObject mergeProfile(JsonObject base, JsonObject snapshot) {
        if (base == null) return snapshot;
        if (isImported(base)) base.addProperty("imported", true);
        else base.remove("imported");
        // Optional fields can disappear intentionally, e.g. after manually moving an anchored HUD.
        base.remove("screen_w");
        base.remove("screen_h");
        JsonObject modules = base.getAsJsonObject("modules");
        modules.remove("hudoptimizer"); // Retired module, not an extension.
        for (var entry : snapshot.getAsJsonObject("modules").entrySet()) {
            JsonObject old = modules.getAsJsonObject(entry.getKey());
            if (old == null) continue;
            if (entry.getValue().getAsJsonObject().has("hud_scale")) old.remove("hud_auto_position");
            JsonObject settings = old.getAsJsonObject("settings");
            if (settings == null) continue;
            // Drop retired inputs only for their registered owner. Intensity would rescale alpha on every load.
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

    /** All values crossing to the writer are immutable paths, flags or detached documents. */
    record Activation(String name, File target, String oldName, File oldFile, Path marker,
                      boolean writeOld, boolean recoveredOld, JsonObject previous, JsonObject creating) {
        boolean switching() {
            return !target.equals(oldFile);
        }

        boolean publish() {
            if (writeOld && !publishSnapshot(oldFile.toPath(), previous, recoveredOld)) return false;
            if (creating != null) {
                Path path = target.toPath();
                if (!ProfileFiles.vacant(path) || !JsonFiles.createProfile(path, creating)) return false;
            }
            if (!switching() || saveActiveName(marker, name)) return true;
            if (creating != null) JsonFiles.rollbackCreation(target.toPath(), creating);
            return false;
        }

        boolean undoPublication() {
            // Keep the last committed marker as backup. Rotating here would back up the discarded target.
            if (switching() && !writeActiveName(marker, oldName, false)) LOG.error("Could not restore active profile metadata");
            if (creating != null) JsonFiles.rollbackCreation(target.toPath(), creating);
            return false;
        }
    }

    boolean deleteProfile(Path target, String activeName) {
        if (!deleteFiles(target)) return false;
        if (backupRefersTo(target)) refreshBackup(activeName);
        return true;
    }

    private boolean backupRefersTo(Path file) {
        String name = readActiveName(backup(marker));
        return name != null && getConfigFile(name).toPath().equals(file);
    }

    private void refreshBackup(String name) {
        if (!writeActiveName(backup(marker), name, false)) {
            LOG.warn("Could not refresh active config metadata backup for {}", name);
        }
    }

    private static boolean deleteFiles(Path target) {
        try {
            var files = ProfileFiles.generations(target);
            for (Path file : files) {
                if (!Files.notExists(file) && !Files.isRegularFile(file)) throw new IOException("Not a profile file: " + file);
            }
            for (Path file : files.reversed()) Files.deleteIfExists(file);
            return true;
        } catch (IOException ex) {
            LOG.error("Could not delete {}", target, ex);
            return false;
        }
    }

    boolean moveProfile(Path from, Path to, boolean active, String newName) {
        List<Path> sources = ProfileFiles.generations(from);
        List<Path> targets = ProfileFiles.generations(to);
        List<Integer> moved = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < sources.size(); i++) {
                Path source = sources.get(i);
                if (Files.notExists(source)) continue;
                if (!Files.isRegularFile(source)) throw new IOException("Not a profile file: " + source);
                Files.move(source, targets.get(i));
                moved.add(i);
            }
            if (moved.isEmpty()) return false;
            if (active && !saveActiveName(newName)) throw new IOException("Could not update active config metadata");
            if (active || backupRefersTo(from)) refreshBackup(newName);
            return true;
        } catch (IOException ex) {
            for (int index : moved.reversed()) undoMove(targets.get(index), sources.get(index), ex);
            LOG.error("Could not rename {} to {}", from, to, ex);
            return false;
        }
    }

    private static void undoMove(Path from, Path to, IOException failure) {
        try {
            Files.move(from, to);
        } catch (IOException rollback) {
            failure.addSuppressed(rollback);
        }
    }

    String nextNewConfigName(String prefix, File active) {
        String[] entries = configsDir.list();
        if (entries == null) {
            LOG.warn("Cannot list config directory {}", configsDir);
            return null;
        }
        // Each entry can reserve one name, plus the active profile before its first save.
        for (int index = 1; index <= entries.length + 2; index++) {
            String candidate = prefix + index;
            if (nameAvailable(candidate, active)) return candidate;
        }
        LOG.warn("Could not reserve a new config name in {}", configsDir);
        return null;
    }
}
