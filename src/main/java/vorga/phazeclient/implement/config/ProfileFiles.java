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
    record Version(String primary, String backup) {
        static final Version EMPTY = new Version(null, null);
    }

    Version version() {
        return new Version(primary.digest(), backup.digest());
    }

    boolean unreadable() {
        return primary.status() == JsonFiles.Status.IO_ERROR || backup.status() == JsonFiles.Status.IO_ERROR;
    }

    static boolean vacant(Path path) {
        for (Path generation : generations(path)) if (!Files.notExists(generation)) return false;
        return true;
    }

    static List<Path> generations(Path path) {
        Path backup = JsonFiles.backup(path);
        return List.of(path, backup, JsonFiles.temporary(path), JsonFiles.temporary(backup));
    }

    static Path displaySource(Path path) {
        for (Path generation : generations(path)) if (!Files.notExists(generation)) return generation;
        return path;
    }

    static ProfileFiles read(Path path) {
        return read(path, false);
    }

    static ProfileFiles read(Path path, boolean flat) {
        return new ProfileFiles(JsonFiles.inspectProfile(path, flat), JsonFiles.inspectProfile(JsonFiles.backup(path), flat));
    }

    private static ProfileFiles stages(Path path, boolean flat) {
        return new ProfileFiles(JsonFiles.inspectProfile(JsonFiles.temporary(path), flat),
                JsonFiles.inspectProfile(JsonFiles.temporary(JsonFiles.backup(path)), flat));
    }

    /** Sharing must not publish a staged file or disclose an older generation of a protected profile. */
    static JsonFiles.Read forExport(Path path) {
        return ProfileLock.run(path.getParent(), new JsonFiles.Read(JsonFiles.Status.IO_ERROR, null),
                () -> exportLocked(path));
    }

    private static JsonFiles.Read exportLocked(Path path) {
        ProfileFiles files = read(path);
        if (files.missing()) files = stages(path, false);
        if (files.primary.protectedFile()) return files.primary;
        if (files.backup.protectedFile()) return files.backup;
        return files.primary.document() != null ? files.primary : files.backup;
    }

    /** Prefer committed files. A lone backup stage can also survive a failed non-atomic move. */
    static ProfileFiles loadLocked(Path path) {
        return loadLocked(path, false);
    }

    static ProfileFiles loadLocked(Path path, boolean flat) {
        ProfileFiles files = read(path, flat);
        if (!files.missing()) return files;
        Path staged = JsonFiles.temporary(path);
        Path stagedBackup = JsonFiles.temporary(JsonFiles.backup(path));
        ProfileFiles candidates = stages(path, flat);
        JsonFiles.Read first = candidates.primary;
        JsonFiles.Read second = candidates.backup;
        // Inspect both slots before touching either one. Never mask an unreadable or newer stage.
        if (first.protectedFile() || second.protectedFile()) return new ProfileFiles(first, second);
        if (first.document() == null && (second.document() != null || first.status() == MISSING)) {
            staged = stagedBackup;
            first = second;
        }
        if (first.document() != null) {
            try {
                // Do not truncate the only complete copy on the next save, or replace a concurrent creation.
                Files.move(staged, path);
                LoggerFactory.getLogger(ProfileFiles.class).warn("Recovered {} from {}", path, staged);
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
