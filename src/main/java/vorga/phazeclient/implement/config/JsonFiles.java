package vorga.phazeclient.implement.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParseException;
import com.google.gson.stream.MalformedJsonException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.CharacterCodingException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** UTF-8 publication shared by .Phaze, active profile metadata and legacy .profile files. */
public final class JsonFiles {
    private static final Logger LOG = LoggerFactory.getLogger(JsonFiles.class);
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    // An explicit null in an opaque profile extension is distinct from an absent field.
    private static final Gson PROFILE_GSON = GSON.newBuilder().serializeNulls().create();

    private JsonFiles() {}

    public static JsonObject read(Path path) {
        return inspect(path).document();
    }

    enum Status { VALID, MISSING, INVALID, IO_ERROR, UNSUPPORTED }

    record Read(Status status, JsonObject document) {
        boolean protectedFile() {
            return status == Status.IO_ERROR || status == Status.UNSUPPORTED;
        }
    }

    static Read inspectProfile(Path path) {
        return inspectProfile(path, false);
    }

    /** Legacy .profile files also allow module entries directly in the root object. */
    public static JsonObject readLegacyProfile(Path path) {
        return inspectProfile(path, true).document();
    }

    public static boolean writeLegacyProfile(Path path, JsonObject document) {
        Read previous = inspectProfile(path, true);
        if (previous.status != Status.MISSING && previous.status != Status.VALID) return false;
        if (previous.status == Status.MISSING && !Files.notExists(temporary(path))) return false;
        return writableStage(path, true) && write(path, document, false);
    }

    private static boolean matchesPublication(Path target, JsonObject published) throws IOException {
        String expected = PROFILE_GSON.toJson(published);
        // Bound reading by our own output even if another process replaced the file with a large one.
        try (Reader reader = Files.newBufferedReader(target)) {
            for (int i = 0; i < expected.length(); i++) {
                if (reader.read() != expected.charAt(i)) return false;
            }
            return reader.read() == -1;
        }
    }

    /** A newer client may have staged the next generation just before it crashed. */
    static boolean writeProfile(Path path, JsonObject document, boolean rotateBackup) {
        if (!writableStage(path, false) || (rotateBackup && !writableStage(backup(path), false))) return false;
        return write(path, document, rotateBackup, PROFILE_GSON);
    }

    /** A recovery, copy or import name is only a candidate. Never replace a stage or primary. */
    static boolean createProfile(Path target, JsonObject document) {
        Path stage = temporary(target);
        boolean created = false;
        try {
            try (Writer writer = Files.newBufferedWriter(stage, StandardOpenOption.CREATE_NEW)) {
                created = true;
                PROFILE_GSON.toJson(document, writer);
            }
            if (!Files.notExists(backup(target)) || !Files.notExists(temporary(backup(target)))) return false;
            Files.move(stage, target);
            created = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            LOG.error("Could not create {}", target, failure);
            return false;
        } finally {
            if (created) deleteTemporary(stage);
        }
    }

    /** Undo this transaction's own copy only. A concurrent save may have taken ownership since publication. */
    static void rollbackCreation(Path target, JsonObject published) {
        try {
            if (Files.notExists(target)) return;
            if (!Files.notExists(backup(target)) || !Files.notExists(temporary(target))
                    || !Files.notExists(temporary(backup(target)))
                    || !matchesPublication(target, published)) {
                LOG.warn("Keeping changed profile after cancelled creation of {}", target);
                return;
            }
            Files.deleteIfExists(target);
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Could not roll back creation of {}", target, failure);
        }
    }

    private static boolean writableStage(Path target, boolean flat) {
        Path stage = temporary(target);
        return Files.notExists(stage) || !inspectProfile(stage, flat).protectedFile();
    }

    private static Read inspectProfile(Path path, boolean flat) {
        Read read = inspect(path);
        if (read.document == null) return read;
        try {
            SettingSerializer.forDocument(read.document);
            if (flat ? read.document.has("modules") && !read.document.get("modules").isJsonObject()
                    : !hasProfileStructure(read.document)) {
                LOG.warn("Malformed profile structure in {}. Preserving its backup", path);
                return new Read(Status.INVALID, null);
            }
            return read;
        } catch (SettingSerializer.UnsupportedVersion unsupported) {
            LOG.warn("{} in {}. Preserving both files", unsupported.getMessage(), path);
            return new Read(Status.UNSUPPORTED, null);
        } catch (IllegalArgumentException malformed) {
            LOG.warn("Malformed profile in {}", path, malformed);
            return new Read(Status.INVALID, null);
        }
    }

    /** Imports and rotation sources must be readable on the next start, even for unregistered modules. */
    static boolean hasProfileStructure(JsonObject document) {
        if (!document.has("modules") || !document.get("modules").isJsonObject()) return false;
        var modules = document.getAsJsonObject("modules");
        for (var entry : modules.entrySet()) {
            if (!entry.getValue().isJsonObject()) return false;
            JsonObject module = entry.getValue().getAsJsonObject();
            if (module.has("enabled")) ConfigScalars.bool(module.get("enabled"));
            if (module.has("key")) ConfigScalars.integer(module.get("key"));
            if (module.has("settings") && !module.get("settings").isJsonObject()) return false;
        }
        return true;
    }

    private static Read inspect(Path path) {
        try (Reader reader = Files.newBufferedReader(path)) {
            JsonObject result = GSON.fromJson(reader, JsonObject.class);
            if (result == null) LOG.warn("Empty JSON file {}", path);
            return new Read(result == null ? Status.INVALID : Status.VALID, result);
        } catch (NoSuchFileException absent) {
            return new Read(Status.MISSING, null);
        } catch (JsonIOException | IOException ex) {
            LOG.warn("Could not read {}", path, ex);
            return new Read(Status.IO_ERROR, null);
        } catch (JsonParseException ex) {
            // Gson wraps some reader failures in JsonSyntaxException, including interrupted disk reads.
            if (ex.getCause() instanceof IOException cause && !(cause instanceof MalformedJsonException)
                    && !(cause instanceof EOFException) && !(cause instanceof CharacterCodingException)) {
                LOG.warn("Could not read {}", path, cause);
                return new Read(Status.IO_ERROR, null);
            }
            LOG.warn("Malformed JSON in {}", path, ex);
            return new Read(Status.INVALID, null);
        }
    }

    public static Path backup(Path target) {
        return target.resolveSibling(target.getFileName() + ".bak");
    }

    static Path temporary(Path target) {
        return target.resolveSibling(target.getFileName() + ".tmp");
    }

    /** Only rotate a verified primary. A failed recovery save must leave the last usable backup intact. */
    public static boolean write(Path target, JsonObject document, boolean rotateBackup) {
        return write(target, document, rotateBackup, GSON);
    }

    private static boolean write(Path target, JsonObject document, boolean rotateBackup, Gson gson) {
        Path tmp = temporary(target);
        Path backup = backup(target);
        Path backupTmp = temporary(backup);
        try {
            Files.createDirectories(target.getParent());
            try (Writer writer = Files.newBufferedWriter(tmp)) {
                gson.toJson(document, writer);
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
