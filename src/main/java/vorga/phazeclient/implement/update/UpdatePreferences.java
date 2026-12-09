package vorga.phazeclient.implement.update;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Atomic notice preference that expires when a different client version is installed. */
final class UpdatePreferences {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeUpdates");
    private final Path file;
    private final String clientVersion;

    private boolean loaded;
    private String ignoredVersion;
    private String ignoredClientVersion;

    UpdatePreferences(Path file, String clientVersion) {
        this.file = file;
        this.clientVersion = clientVersion;
    }

    private static final class Holder {
        private static final UpdatePreferences INSTANCE = new UpdatePreferences(
                FabricLoader.getInstance().getGameDir().resolve("Phaze").resolve("files").resolve("updates.json"),
                UpdateService.currentVersion());
    }

    static UpdatePreferences get() {
        return Holder.INSTANCE;
    }

    synchronized boolean isIgnored(String version) {
        if (!loaded) load();
        return version != null && clientVersion.equals(ignoredClientVersion);
    }

    synchronized void ignore(String version) {
        if (!loaded) load();
        ignoredVersion = version;
        ignoredClientVersion = clientVersion;
        save();
    }

    private synchronized void load() {
        if (loaded) return;
        try {
            if (Files.exists(file)) {
                JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("ignoredVersion") && root.get("ignoredVersion").isJsonPrimitive()) {
                    ignoredVersion = root.get("ignoredVersion").getAsString();
                }
                if (root.has("ignoredClientVersion") && root.get("ignoredClientVersion").isJsonPrimitive()) {
                    ignoredClientVersion = root.get("ignoredClientVersion").getAsString();
                } else if (ignoredVersion != null) {
                    // Migrate the previous per-release preference to the installed client version.
                    if (UpdateService.compareVersions(clientVersion, ignoredVersion) >= 0) {
                        ignoredVersion = null;
                    } else {
                        ignoredClientVersion = clientVersion;
                    }
                    save();
                }
                if (ignoredClientVersion != null && !clientVersion.equals(ignoredClientVersion)) {
                    ignoredVersion = null;
                    ignoredClientVersion = null;
                    save();
                }
            }
        } catch (Exception error) {
            LOG.debug("Update preferences could not be read", error);
        } finally {
            loaded = true;
        }
    }

    private void save() {
        JsonObject root = new JsonObject();
        if (ignoredVersion != null) root.addProperty("ignoredVersion", ignoredVersion);
        if (ignoredClientVersion != null) root.addProperty("ignoredClientVersion", ignoredClientVersion);
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception error) {
            LOG.debug("Update preferences could not be saved", error);
        }
    }
}
