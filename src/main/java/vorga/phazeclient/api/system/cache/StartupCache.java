package vorga.phazeclient.api.system.cache;

import vorga.phazeclient.api.system.logging.FailureNotice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public final class StartupCache {
    private static final int MAGIC = 0x50485A43, VERSION = 1;
    public static final int MAX_ENTRY_BYTES = 32 * 1024 * 1024;
    public static final long DEFAULT_BUDGET = 64L * 1024 * 1024;
    private final Path directory;
    private final String build;
    private final long budget;
    private long hits, misses, writes;

    public StartupCache(Path directory, String build) {
        this(directory, build, DEFAULT_BUDGET);
    }

    public StartupCache(Path directory, String build, long budget) {
        this.directory = directory;
        this.build = build;
        this.budget = Math.max(0, budget);
    }

    public Path directory() { return directory; }
    public String build() { return build; }
    public synchronized long hits() { return hits; }
    public synchronized long misses() { return misses; }
    public synchronized long writes() { return writes; }

    public Path file(String name) {
        return directory.resolve(hash(name.getBytes(StandardCharsets.UTF_8)) + ".phc");
    }

    public synchronized byte[] read(String name, String source) {
        Path path = file(name);
        try {
            long fileSize = Files.size(path);
            if (fileSize <= 0 || fileSize > MAX_ENTRY_BYTES + 65536L) throw new IOException("Cache size");
            try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
                if (input.readInt() != MAGIC || input.readInt() != VERSION
                        || !input.readUTF().equals(build) || !input.readUTF().equals(source)) {
                    misses++;
                    return null;
                }
                int length = input.readInt();
                long checksum = input.readLong();
                if (length < 0 || length > MAX_ENTRY_BYTES) throw new IOException("Cache payload size");
                try (var gzip = new GZIPInputStream(input)) {
                    byte[] bytes = gzip.readNBytes(length);
                    if (bytes.length != length || gzip.read() != -1 || crc(bytes) != checksum) {
                        throw new IOException("Cache checksum");
                    }
                    hits++;
                    return bytes;
                }
            }
        } catch (NoSuchFileException cold) {
            misses++;
            return null;
        } catch (IOException | SecurityException failure) {
            FailureNotice.CACHE_READ.warnOnce(failure);
            misses++;
            return null;
        }
    }

    public synchronized void write(String name, String source, byte[] bytes) {
        if (bytes.length > MAX_ENTRY_BYTES || budget == 0) return;
        Path temporary = null;
        try {
            Files.createDirectories(directory);
            temporary = Files.createTempFile(directory, "entry-", ".tmp");
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
                output.writeInt(MAGIC);
                output.writeInt(VERSION);
                output.writeUTF(build);
                output.writeUTF(source);
                output.writeInt(bytes.length);
                output.writeLong(crc(bytes));
                try (var gzip = new GZIPOutputStream(output)) { gzip.write(bytes); }
            }
            if (Files.size(temporary) > budget) return;
            try {
                Files.move(temporary, file(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file(name), StandardCopyOption.REPLACE_EXISTING);
            }
            temporary = null;
            writes++;
            trim();
        } catch (IOException | SecurityException failure) {
            FailureNotice.CACHE_WRITE.warnOnce(failure);
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException | SecurityException cleanup) { FailureNotice.CACHE_CLEANUP.warnOnce(cleanup); }
            }
        }
    }

    private record Entry(Path path, long modified, long bytes) {}

    public synchronized void trim() {
        var entries = new ArrayList<Entry>();
        long total = 0;
        try (var paths = Files.walk(directory, 2)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                String name = path.getFileName().toString();
                if (!name.endsWith(".phc") && !name.endsWith(".png")) continue;
                try {
                    var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isRegularFile()) continue;
                    entries.add(new Entry(path, attributes.lastModifiedTime().toMillis(), attributes.size()));
                    total += attributes.size();
                } catch (NoSuchFileException removed) {
                    continue;
                } catch (IOException | SecurityException failure) {
                    FailureNotice.CACHE_TRIM.warnOnce(failure);
                }
            }
        } catch (NoSuchFileException cold) {
            return;
        } catch (IOException | UncheckedIOException | SecurityException failure) {
            FailureNotice.CACHE_TRIM.warnOnce(failure);
        }
        if (total <= budget) return;
        entries.sort(Comparator.comparingLong(Entry::modified));
        for (Entry entry : entries) {
            if (total <= budget) break;
            try {
                Files.deleteIfExists(entry.path());
                total -= entry.bytes();
            } catch (IOException | SecurityException failure) {
                // A locked thumbnail must not block eviction of every other entry.
                FailureNotice.CACHE_TRIM.warnOnce(failure);
            }
        }
    }

    private static long crc(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return crc.getValue();
    }

    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
