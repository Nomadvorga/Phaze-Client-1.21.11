package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static vorga.phazeclient.implement.config.JsonFiles.Status.MISSING;
import static vorga.phazeclient.implement.config.JsonFiles.Status.UNSUPPORTED;

/** Read both generations before a load or a rotation. A newer format is not file corruption. */
record ProfileFiles(JsonFiles.Read primary, JsonFiles.Read backup) {
    static boolean vacant(Path path) {
        return Files.notExists(path) && Files.notExists(JsonFiles.backup(path))
                && Files.notExists(JsonFiles.temporary(path));
    }

    static List<Path> generations(Path path) {
        return List.of(path, JsonFiles.backup(path), JsonFiles.temporary(path));
    }

    static Path displaySource(Path path) {
        if (!Files.notExists(path)) return path;
        Path backup = JsonFiles.backup(path);
        return Files.notExists(backup) ? JsonFiles.temporary(path) : backup;
    }

    static ProfileFiles read(Path path) {
        return new ProfileFiles(JsonFiles.inspectProfile(path), JsonFiles.inspectProfile(JsonFiles.backup(path)));
    }

    /** Only a first save can leave the staging file as the sole generation. A committed copy always wins. */
    static ProfileFiles forLoad(Path path) {
        ProfileFiles files = read(path);
        if (!files.missing()) return files;
        Path staged = JsonFiles.temporary(path);
        JsonFiles.Read first = JsonFiles.inspectProfile(staged);
        if (first.document() != null) {
            try {
                // Do not truncate the only complete copy on the next save, or replace a concurrent creation.
                Files.move(staged, path);
                LoggerFactory.getLogger(ProfileFiles.class).warn("Recovered interrupted first save of {}", path);
            } catch (IOException failure) {
                LoggerFactory.getLogger(ProfileFiles.class).warn("Could not restore {}", staged, failure);
                first = new JsonFiles.Read(JsonFiles.Status.IO_ERROR, null);
            }
        }
        return new ProfileFiles(first, files.backup());
    }

    boolean missing() {
        return primary.status() == MISSING && backup.status() == MISSING;
    }

    boolean unsupported() {
        return primary.status() == UNSUPPORTED || backup.status() == UNSUPPORTED;
    }

    boolean protectedFile() {
        return primary.protectedFile() || backup.protectedFile();
    }
}
