package vorga.phazeclient.implement.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParseException;
import com.google.gson.stream.MalformedJsonException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** UTF-8 publication shared by .Phaze, active profile metadata and legacy .profile files. */
public final class JsonFiles {
    private static final Logger LOG = LoggerFactory.getLogger(JsonFiles.class);
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    // An explicit null in an opaque profile extension is distinct from an absent field.
    private static final Gson PROFILE_GSON = GSON.newBuilder().serializeNulls().create();

    private JsonFiles() {}

    public static JsonObject read(Path path) {
        return inspectMetadata(path).document();
    }

    static Read inspectMetadata(Path path) {
        return inspect(path, false);
    }

    enum Status { VALID, MISSING, INVALID, IO_ERROR, UNSUPPORTED }

    record Read(Status status, JsonObject document, String digest) {
        Read(Status status, JsonObject document) {
            this(status, document, null);
        }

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

    record Write(boolean saved, boolean rotated, String digest) {}

    /** A newer client may have staged the next generation just before it crashed. */
    static Write writeProfile(Path path, JsonObject document, boolean rotateBackup, String retryDigest) {
        return writeProfile(path, document, rotateBackup, retryDigest, false);
    }

    static Write writeProfile(Path path, JsonObject document, boolean rotateBackup, String retryDigest, boolean flat) {
        if (!writableStage(path, flat) || !writableStage(backup(path), flat)) {
            return new Write(false, false, null);
        }
        return write(path, document, rotateBackup, PROFILE_GSON, true, retryDigest);
    }

    /** A recovery, copy or import name is only a candidate. Never replace a stage or primary. */
    static boolean createProfile(Path target, JsonObject document) {
        return createProfileDigest(target, document) != null;
    }

    static String createProfileDigest(Path target, JsonObject document) {
        Path stage = temporary(target);
        boolean created = false;
        try {
            String digest;
            try (FileChannel channel = FileChannel.open(stage, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                created = true;
                digest = stage(channel, document, PROFILE_GSON, true);
            }
            if (!Files.notExists(backup(target)) || !Files.notExists(temporary(backup(target)))) return null;
            Files.move(stage, target);
            created = false;
            return digest;
        } catch (IOException | RuntimeException failure) {
            LOG.error("Could not create {}", target, failure);
            return null;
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

    static Read inspectProfile(Path path, boolean flat) {
        Read read = inspect(path, true);
        if (read.document == null) return read;
        try {
            SettingMigrations.forDocument(read.document);
            if (flat ? read.document.has("modules") && !read.document.get("modules").isJsonObject()
                    : !hasProfileStructure(read.document)) {
                LOG.warn("Malformed profile structure in {}. Preserving its backup", path);
                return new Read(Status.INVALID, null, read.digest);
            }
            return read;
        } catch (SettingMigrations.UnsupportedVersion unsupported) {
            LOG.warn("{} in {}. Preserving both files", unsupported.getMessage(), path);
            return new Read(Status.UNSUPPORTED, null, read.digest);
        } catch (IllegalArgumentException malformed) {
            LOG.warn("Malformed profile in {}", path, malformed);
            return new Read(Status.INVALID, null, read.digest);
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

    private static Read inspect(Path path, boolean versioned) {
        MessageDigest digest = versioned ? sha256() : null;
        try (InputStream input = versioned ? new DigestInputStream(Files.newInputStream(path), digest)
                : Files.newInputStream(path);
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()))) {
            try {
                JsonObject result = GSON.fromJson(reader, JsonObject.class);
                if (result == null) LOG.warn("Empty JSON file {}", path);
                return new Read(result == null ? Status.INVALID : Status.VALID, result, hex(digest));
            } catch (JsonIOException ex) {
                LOG.warn("Could not read {}", path, ex);
                return new Read(Status.IO_ERROR, null);
            } catch (JsonParseException ex) {
                // Gson wraps some reader failures in JsonSyntaxException, including interrupted disk reads.
                if (ex.getCause() instanceof IOException cause && !(cause instanceof MalformedJsonException)
                        && !(cause instanceof EOFException) && !(cause instanceof CharacterCodingException)) {
                    throw cause;
                }
                // Include the unread tail of a broken primary. A backup restore must compare both generations.
                if (versioned) input.transferTo(OutputStream.nullOutputStream());
                LOG.warn("Malformed JSON in {}", path, ex);
                return new Read(Status.INVALID, null, hex(digest));
            }
        } catch (NoSuchFileException absent) {
            return new Read(Status.MISSING, null);
        } catch (IOException ex) {
            LOG.warn("Could not read {}", path, ex);
            return new Read(Status.IO_ERROR, null);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String hex(MessageDigest digest) {
        return digest == null ? null : HexFormat.of().formatHex(digest.digest());
    }

    public static Path backup(Path target) {
        return target.resolveSibling(target.getFileName() + ".bak");
    }

    static Path temporary(Path target) {
        return target.resolveSibling(target.getFileName() + ".tmp");
    }

    /** Only rotate a verified primary. A failed recovery save must leave the last usable backup intact. */
    public static boolean write(Path target, JsonObject document, boolean rotateBackup) {
        return write(target, document, rotateBackup, GSON, false, null).saved();
    }

    static boolean writeMetadata(Path target, JsonObject document, boolean rotateBackup) {
        return write(target, document, rotateBackup, GSON, true, null).saved();
    }

    private static Write write(Path target, JsonObject document, boolean rotateBackup, Gson gson,
                               boolean durable, String retryDigest) {
        Path tmp = temporary(target);
        Path backup = backup(target);
        Path backupTmp = temporary(backup);
        boolean staged = false;
        boolean copying = false;
        boolean rotated = false;
        try {
            Files.createDirectories(target.getParent());
            String digest;
            try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                staged = true;
                digest = stage(channel, document, gson, durable);
            }
            if (retryDigest != null && retryDigest.equals(digest)) {
                deleteTemporary(tmp);
                return new Write(true, false, digest);
            }
            if (rotateBackup) {
                try (FileChannel channel = FileChannel.open(backupTmp, StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    copying = true;
                    Files.copy(target, Channels.newOutputStream(channel));
                    if (durable) channel.force(true);
                }
                replace(backupTmp, backup);
                rotated = true;
            }
            replace(tmp, target);
            return new Write(true, rotated, digest);
        } catch (IOException | RuntimeException ex) {
            LOG.error("Could not save {}", target, ex);
            if (staged) deleteTemporary(tmp);
            if (copying && !rotated) deleteTemporary(backupTmp);
            return new Write(false, rotated, null);
        }
    }

    private static String stage(FileChannel channel, JsonObject document, Gson gson, boolean durable) throws IOException {
        MessageDigest digest = gson == PROFILE_GSON ? sha256() : null;
        OutputStream bytes = Channels.newOutputStream(channel);
        if (digest != null) bytes = new DigestOutputStream(bytes, digest);
        try (Writer writer = new BufferedWriter(new OutputStreamWriter(bytes, StandardCharsets.UTF_8.newEncoder()))) {
            gson.toJson(document, writer);
            writer.flush();
            if (durable) channel.force(true);
        }
        return hex(digest);
    }

    /** The legacy marker is a plain UTF-8 name, never a quoted JSON string. */
    static boolean writeMarker(Path target, String name) {
        Path stage = null;
        try {
            Files.createDirectories(target.getParent());
            stage = Files.createTempFile(target.getParent(), "current_config-", ".tmp");
            try (FileChannel channel = FileChannel.open(stage, StandardOpenOption.WRITE)) {
                var buffer = StandardCharsets.UTF_8.encode(name);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            replace(stage, target);
            return true;
        } catch (IOException failure) {
            LOG.error("Could not save {}", target, failure);
            if (stage != null) deleteTemporary(stage);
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
