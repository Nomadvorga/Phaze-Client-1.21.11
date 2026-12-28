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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.config.JsonFiles.backup;

/** Filesystem boundary. No module, menu or client state may cross onto the I/O thread. */
final class ProfileStorage {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileStorage.class);
    private final File configsDir;
    private final Path marker;

    // Accessed in queue order. An owner handoff/join always precedes the next operation.
    private record Baseline(ProfileFiles.Version version, boolean recovered) {}
    private final Map<Path, Baseline> known = new HashMap<>();
    private String pendingConflict;
    private String detached;
    private String recoveryMarker;
    private String retryMarker;
    private ProfileFiles.Version recoverySource;

    ProfileStorage(File minecraftDir) {
        File configDir = new File(minecraftDir, "Phaze");
        configsDir = new File(configDir, "configs");
        marker = configDir.toPath().resolve("files/current_config.json");
    }

    File directory() {
        return configsDir;
    }

    private <T> T locked(T failure, Supplier<T> work) {
        return ProfileLock.run(configsDir.toPath(), failure, work);
    }

    record Selection(String name, ProfileFiles files, String markerName) {}

    Selection candidate(String name) {
        return name == null ? null : new Selection(name, null, activeName());
    }

    Selection readSelection(String requested) {
        recoverySource = null;
        return locked(null, () -> {
            String markerName = activeName();
            String name = requested != null ? requested : markerName;
            ProfileFiles files = ProfileFiles.loadLocked(getConfigFile(name).toPath());
            if (!files.unreadable() && name.equals(markerName)) recoverySource = files.version();
            if (requested == null && files.missing()) ensureDirectories();
            return new Selection(name, files, markerName);
        });
    }

    Selection readStartup() {
        return readSelection(null);
    }

    record Initial(String name, boolean vacant) {}

    Initial initialize() {
        ensureDirectories();
        return locked(new Initial("default", false), () -> {
            String name = activeName();
            return new Initial(name, ProfileFiles.vacant(getConfigFile(name).toPath()));
        });
    }

    void loaded(Path path, ProfileFiles.Version version, boolean recovered) {
        known.put(path.toAbsolutePath().normalize(), new Baseline(version, recovered));
    }

    void switched() {
        detached = null;
        recoveryMarker = null;
        retryMarker = null;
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
        return readActiveName(path, JsonFiles.read(path));
    }

    private static String readActiveName(Path path, JsonObject json) {
        if (json == null) return null;
        var value = json.get("current_config");
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                && validName(value.getAsString())) return value.getAsString();
        LOG.warn("Invalid active config name in {}", path);
        return null;
    }

    record Recovery(String name, boolean markerSaved) {}

    Recovery createRecovery(File failed, JsonObject snapshot) {
        return locked(null, () -> {
            String name = createSeparate("recovered-", failed, snapshot);
            if (name == null) return null;
            // Do not claim another client's newer selection. Retry a failed marker on the same recovery.
            String prior = activeName();
            if (!getConfigFile(prior).equals(failed) || recoverySource == null
                    || !recoverySource.equals(ProfileFiles.read(failed.toPath()).version())) {
                detached = name;
                return new Recovery(name, true);
            }
            recoveryMarker = prior;
            return new Recovery(name, ensureMarker(name));
        });
    }

    private String createSeparate(String prefix, File source, JsonObject snapshot) {
        String name = nextNewConfigName(prefix, source);
        return name != null && create(getConfigFile(name).toPath(), snapshot) ? name : null;
    }

    private boolean create(Path path, JsonObject snapshot) {
        if (!ProfileFiles.vacant(path)) return false;
        String digest = JsonFiles.createProfileDigest(path, snapshot);
        if (digest == null) return false;
        loaded(path, new ProfileFiles.Version(digest, null), false);
        return true;
    }

    private boolean ensureMarker(String name) {
        if (name.equals(detached)) return true;
        JsonFiles.Read read = JsonFiles.inspectMetadata(marker);
        if (read.protectedFile()) {
            retryMarker = name;
            return false;
        }
        String previous = readActiveName(marker, read.document());
        if (!name.equals(previous)) {
            String selected = previous == null ? readActiveName(backup(marker)) : previous;
            if (selected == null) selected = "default";
            if (!name.equals(selected) && !selected.equals(recoveryMarker)) return true;
            if (!writeActiveName(marker, name, previous != null)) {
                retryMarker = name;
                return false;
            }
        }
        retryMarker = null;
        recoveryMarker = null;
        return true;
    }

    private boolean saveActiveName(String name) {
        JsonFiles.Read read = JsonFiles.inspectMetadata(marker);
        if (read.protectedFile()) return false;
        String previous = readActiveName(marker, read.document());
        if (name.equals(previous)) return true;
        return writeActiveName(marker, name, previous != null);
    }

    private static boolean writeActiveName(Path marker, String name, boolean rotateBackup) {
        JsonObject json = new JsonObject();
        json.addProperty("current_config", name);
        return JsonFiles.writeMetadata(marker, json, rotateBackup);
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

    /** A final save can be queued behind a conflicting autosave, before the owner observes the redirect. */
    boolean save(File file, JsonObject snapshot, boolean active, boolean updateMarker) {
        return locked(false, () -> {
            File target = active && pendingConflict != null ? getConfigFile(pendingConflict) : file;
            if (!publishSnapshot(target, snapshot, active)) return false;
            return !updateMarker || pendingConflict != null || ensureMarker(baseName(target));
        });
    }

    private static String baseName(File file) {
        String name = file.getName();
        return name.substring(0, name.length() - ".Phaze".length());
    }

    String takeConflict() {
        String name = pendingConflict;
        pendingConflict = null;
        return name;
    }

    private boolean publishSnapshot(File target, JsonObject snapshot, boolean active) {
        Path path = target.toPath();
        ProfileFiles files = ProfileFiles.read(path);
        if (files.unreadable()) return false;
        Baseline expected = known.get(path.toAbsolutePath().normalize());
        if (expected != null && !expected.version.equals(files.version())) {
            if (!active) {
                LOG.warn("Refusing to overwrite {} after an external change", target);
                return false;
            }
            String name = createSeparate("conflict-", target, snapshot);
            if (name == null) return false;
            pendingConflict = detached = name;
            recoveryMarker = null;
            LOG.warn("Profile {} changed on disk. Saved local changes separately to {}", target, name);
            return true;
        }
        if (files.protectedFile() || (files.missing() && !ProfileFiles.vacant(path))) return false;
        JsonObject existing = expected != null && expected.recovered ? null : files.primary().document();
        JsonObject base = existing != null ? existing : files.backup().document();
        // Retrying a failed marker must not rotate an identical primary over the previous good backup.
        String retryDigest = active && baseName(target).equals(retryMarker) ? files.primary().digest() : null;
        JsonFiles.Write result = JsonFiles.writeProfile(path, mergeProfile(base, snapshot), existing != null, retryDigest);
        if (result.saved() || result.rotated()) {
            // A failed final move may already have installed our backup. Never adopt arbitrary disk contents.
            String primary = result.saved() ? result.digest() : files.primary().digest();
            String backup = result.rotated() ? files.primary().digest() : files.backup().digest();
            loaded(path, new ProfileFiles.Version(primary, backup), false);
        }
        return result.saved();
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

    /** Revalidate the selected bytes inside the same critical section as the outgoing save and marker. */
    record Activation(ProfileStorage storage, File target, File oldFile, boolean writeOld,
                      Selection selection, JsonObject previous, JsonObject creating) {
        boolean switching() {
            return !target.equals(oldFile);
        }

        boolean publish() {
            // No publication on startup or explicit reload. A later save still compares the bytes read.
            if (!switching()) return true;
            return storage.locked(false, () -> {
                if (!selection.markerName.equals(storage.activeName())) return false;
                if (creating == null && !unchanged(target.toPath(), selection.files.version())) return false;
                if (creating != null && !ProfileFiles.vacant(target.toPath())) return false;
                if (writeOld && (!storage.publishSnapshot(oldFile, previous, true)
                        || storage.pendingConflict != null)) return false;
                if (creating != null && !storage.create(target.toPath(), creating)) return false;
                if (storage.saveActiveName(selection.name)) return true;
                if (creating != null) JsonFiles.rollbackCreation(target.toPath(), creating);
                return false;
            });
        }

        boolean undoPublication() {
            if (!switching()) return false;
            return storage.locked(false, () -> {
                // A second client may have selected another card while the owner was applying this one.
                if (!selection.name.equals(readActiveName(storage.marker))) return false;
                if (!writeActiveName(storage.marker, selection.markerName, false)) {
                    LOG.error("Could not restore active profile metadata");
                    return false; // Never remove the card still referenced by the marker.
                }
                if (creating != null) JsonFiles.rollbackCreation(target.toPath(), creating);
                return false;
            });
        }
    }

    private static boolean unchanged(Path path, ProfileFiles.Version expected) {
        ProfileFiles files = ProfileFiles.read(path);
        return !files.protectedFile() && files.version().equals(expected)
                && (!files.missing() || ProfileFiles.vacant(path));
    }

    private boolean changedSinceLoad(Path path) {
        Baseline baseline = known.get(path.toAbsolutePath().normalize());
        return baseline != null && !unchanged(path, baseline.version);
    }

    boolean deleteProfile(Path target, String activeName) {
        return locked(false, () -> {
            String selected = activeName();
            if (!selected.equals(activeName) && getConfigFile(selected).toPath().equals(target)) return false;
            if (changedSinceLoad(target) || !deleteFiles(target)) return false;
            loaded(target, ProfileFiles.Version.EMPTY, false);
            if (backupRefersTo(target)) refreshBackup(selected);
            return true;
        });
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
        return locked(false, () -> {
            if (!ProfileFiles.vacant(to) || changedSinceLoad(from)) return false;
            boolean selected = getConfigFile(activeName()).toPath().equals(from);
            if (selected && !active) return false;
            if (!moveLocked(from, to, selected, newName)) return false;
            Baseline moved = known.remove(from.toAbsolutePath().normalize());
            if (moved != null) known.put(to.toAbsolutePath().normalize(), moved);
            if (active && !selected) detached = newName;
            return true;
        });
    }

    private boolean moveLocked(Path from, Path to, boolean active, String newName) {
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
