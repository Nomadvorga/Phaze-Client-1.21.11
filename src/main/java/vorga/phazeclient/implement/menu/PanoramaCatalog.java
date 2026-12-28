package vorga.phazeclient.implement.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipException;

/** Worker-confined archive metadata. A failed directory read never replaces a valid listing. */
final class PanoramaCatalog {
    private static final Logger LOG = LoggerFactory.getLogger(PanoramaCatalog.class);
    private Map<String, Entry> previous = Map.of();

    private record Revision(long size, FileTime modified, Object fileKey) {
        static Revision read(Path path) throws IOException {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attrs.isRegularFile()) return null;
            return new Revision(attrs.size(), attrs.lastModifiedTime(), attrs.fileKey());
        }
    }

    record Entry(String id, Path path, Revision revision, boolean valid) {
        boolean unchanged() throws IOException {
            return revision.equals(Revision.read(path));
        }

        /** A ZIP can be replaced while an open stream still reads its previous contents. */
        <T extends AutoCloseable> T readIfUnchanged(Callable<T> decode) throws Exception {
            if (!unchanged()) return null;
            T value = decode.call();
            if (value == null) return null;
            boolean current = false;
            try {
                current = unchanged();
                return current ? value : null;
            } finally {
                if (!current) value.close();
            }
        }

        long stamp() {
            // The cache key need not be used as proof that a file shown for deletion is still the same.
            long stamp = revision.size * 31 + revision.modified.to(TimeUnit.NANOSECONDS);
            return stamp * 31 + Objects.hashCode(revision.fileKey);
        }
    }

    record Import(List<String> ids, List<Entry> entries) { }

    static String idForArchiveName(String name) {
        return "custom:" + name.toLowerCase(Locale.ROOT);
    }

    /** An occupied name can belong to a user. Keep alternate downloads discoverable across restarts. */
    static final class Download {
        private final String name;
        private final String stem;
        private final String preferredId;
        private final Pattern alternative;

        Download(String name) {
            this.name = name;
            stem = name.substring(0, name.length() - ".zip".length());
            preferredId = idForArchiveName(name);
            alternative = Pattern.compile(Pattern.quote(idForArchiveName(stem)) + " \\(phaze [1-9][0-9]*\\)\\.zip");
        }

        String installedId(Set<String> ids) {
            if (ids.contains(preferredId)) return preferredId;
            for (String id : ids) if (alternative.matcher(id).matches()) return id;
            return null;
        }

        Path existing(Path directory) throws IOException {
            Path primary = directory.resolve(name);
            if (Files.isRegularFile(primary) && validateArchive(primary)) return primary;
            // The first click can precede catalog publication, including after a restart.
            try (var files = Files.list(directory)) {
                var matches = files.filter(path -> alternative.matcher(idForArchiveName(path.getFileName().toString())).matches())
                        .sorted().toList();
                for (Path path : matches) {
                    if (Files.isRegularFile(path) && validateArchive(path)) return path;
                }
            }
            return null;
        }

        Path publish(Path pending, Path directory) throws IOException {
            PanoramaArchive.validate(pending);
            // A competing import may have taken the name while the HTTP request was in flight.
            for (int suffix = 0; ; suffix++) {
                Path target = directory.resolve(suffix == 0 ? name : stem + " (Phaze " + suffix + ").zip");
                try {
                    return Files.move(pending, target);
                } catch (FileAlreadyExistsException occupied) {
                    // No replacement or deletion of an existing file, even if its ZIP is unreadable.
                }
            }
        }
    }

    List<Entry> scan() throws IOException {
        return scan(MenuPanoramaRegistry.getPanoramasDirectory());
    }

    List<Entry> scan(Path directory) throws IOException {
        Files.createDirectories(directory);
        List<Path> archives;
        try (var files = Files.list(directory)) {
            archives = files.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .toList();
        }
        Map<String, Entry> next = new LinkedHashMap<>();
        for (Path path : archives) {
            String id = idForArchiveName(path.getFileName().toString());
            Entry known = previous.get(id);
            try {
                Revision revision = Revision.read(path);
                if (revision == null) continue;
                if (known != null && known.path.equals(path) && known.revision.equals(revision)) {
                    next.put(id, known);
                    continue;
                }
                next.put(id, new Entry(id, path, revision, validateArchive(path)));
            } catch (NoSuchFileException removed) {
                LOG.debug("Panorama disappeared during scan: {}", path.getFileName());
            } catch (IOException unavailable) {
                // File locks can outlive a single scan. Keep the last descriptor and retry the new revision.
                if (known != null && known.path.equals(path)) next.put(id, known);
                LOG.debug("Cannot read panorama {} during scan", path.getFileName(), unavailable);
            }
        }
        previous = next;
        return next.values().stream().filter(Entry::valid).toList();
    }

    private static boolean validateArchive(Path path) throws IOException {
        try {
            PanoramaArchive.validate(path);
            return true;
        } catch (ZipException | IllegalArgumentException invalid) {
            LOG.warn("Skipping invalid panorama {} ({})", path.getFileName(), invalid.getClass().getSimpleName());
            return false;
        }
    }

    Import importArchives(List<Path> paths) throws IOException {
        Files.createDirectories(MenuPanoramaRegistry.getPanoramasDirectory());
        List<String> importedIds = new ArrayList<>();
        for (Path path : paths) {
            if (path == null || !Files.isRegularFile(path)) continue;
            String fileName = path.getFileName().toString();
            if (!fileName.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;

            try {
                Path target = resolveImportTarget(path);
                Path sourceAbsolute = path.toAbsolutePath().normalize();
                Path targetAbsolute = target.toAbsolutePath().normalize();
                if (!sourceAbsolute.equals(targetAbsolute)) {
                    PanoramaArchive.importFile(path, target);
                }
                importedIds.add(idForArchiveName(target.getFileName().toString()));
            } catch (IOException | RuntimeException t) {
                LOG.warn("Cannot import panorama {}", path.getFileName(), t);
            }
        }

        return new Import(List.copyOf(importedIds), scan());
    }

    private static Path resolveImportTarget(Path source) throws IOException {
        Path directory = MenuPanoramaRegistry.getPanoramasDirectory();
        Path sourceAbsolute = source.toAbsolutePath().normalize();
        if (sourceAbsolute.getParent() != null && sourceAbsolute.getParent().equals(directory.toAbsolutePath().normalize())) {
            return sourceAbsolute;
        }

        String originalName = sanitizeArchiveFileName(source.getFileName().toString());
        String baseName = originalName;
        String extension = ".zip";
        int dot = originalName.toLowerCase(Locale.ROOT).lastIndexOf(".zip");
        if (dot >= 0) {
            baseName = originalName.substring(0, dot);
        }

        Path candidate = directory.resolve(originalName);
        int index = 2;
        while (Files.exists(candidate)) {
            candidate = directory.resolve(baseName + " (" + index++ + ")" + extension);
        }
        return candidate;
    }

    private static String sanitizeArchiveFileName(String fileName) {
        String safe = fileName == null ? "panorama.zip" : fileName.trim();
        if (safe.isEmpty()) safe = "panorama.zip";
        safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!safe.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            safe = safe + ".zip";
        }
        return safe;
    }
}
