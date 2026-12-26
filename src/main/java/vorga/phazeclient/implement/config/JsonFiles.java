package vorga.phazeclient.implement.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** UTF-8 publication shared by .Phaze, active profile metadata and legacy .profile files. */
public final class JsonFiles {
    private static final Logger LOG = LoggerFactory.getLogger(JsonFiles.class);
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private JsonFiles() {}

    public static JsonObject read(Path path) {
        if (Files.notExists(path)) return null;
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonObject result = GSON.fromJson(reader, JsonObject.class);
            if (result == null) LOG.warn("Empty JSON file {}", path);
            return result;
        } catch (JsonParseException | IOException ex) {
            LOG.warn("Could not read {}", path, ex);
            return null;
        }
    }

    public static Path backup(Path target) {
        return target.resolveSibling(target.getFileName() + ".bak");
    }

    /** Only rotate a verified primary. A failed recovery save must leave the last usable backup intact. */
    public static boolean write(Path target, JsonObject document, boolean rotateBackup) {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Path backup = backup(target);
        Path backupTmp = backup.resolveSibling(backup.getFileName() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            try (Writer writer = Files.newBufferedWriter(tmp)) {
                GSON.toJson(document, writer);
            }
            if (rotateBackup) {
                Files.copy(target, backupTmp, StandardCopyOption.REPLACE_EXISTING);
                replace(backupTmp, backup);
            }
            replace(tmp, target);
            return true;
        } catch (IOException | RuntimeException ex) {
            LOG.error("Could not save {}", target, ex);
            deleteTemporary(tmp);
            if (rotateBackup) deleteTemporary(backupTmp);
            return false;
        }
    }

    private static void replace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTemporary(Path path) {
        try {
            if (Files.isRegularFile(path)) Files.deleteIfExists(path);
        } catch (IOException ex) {
            LOG.warn("Could not remove temporary file {}", path, ex);
        }
    }
}
