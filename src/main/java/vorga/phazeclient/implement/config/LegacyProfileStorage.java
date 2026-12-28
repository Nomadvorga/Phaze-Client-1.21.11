package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** One synchronized menu owner per session. Only disk operations run under the shared profile lock. */
public final class LegacyProfileStorage {
    public static final String DEFAULT = "DEFAULT";
    private static final Logger LOG = LoggerFactory.getLogger(LegacyProfileStorage.class);
    private static final Pattern GENERATION = Pattern.compile("(?i)^(.+)\\.profile(?:\\.bak)?(?:\\.tmp)?$");
    private final Path directory;
    private final Path marker;
    private final Map<String, Entry> catalog = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private Entry active;

    private record Entry(String name, ProfileFiles.Version version, boolean recovered) {}

    /** Carries the bytes inspected before decoding. The menu can neither forge nor advance a generation. */
    public static final class Selection {
        private final LegacyProfileStorage owner;
        private final Entry entry;
        private final ProfileFiles files;
        private final String marker;

        private Selection(LegacyProfileStorage owner, String name, ProfileFiles files, String marker) {
            this.owner = owner;
            this.entry = new Entry(name, files.version(), false);
            this.files = files;
            this.marker = marker;
        }

        public String name() { return entry.name; }
        public JsonObject primary() { return files.primary().document(); }
        public JsonObject backup() { return files.backup().document(); }
    }

    public LegacyProfileStorage(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
        marker = this.directory.resolveSibling("files").resolve("current_config");
    }

    public String activeName() { return active == null ? DEFAULT : active.name; }

    public boolean isActive(String name) {
        return active != null && key(active.name).equalsIgnoreCase(key(name));
    }

    public List<String> names() {
        return catalog.values().stream().map(Entry::name)
                .sorted(Comparator.comparing((String name) -> !DEFAULT.equalsIgnoreCase(name))
                        .thenComparing(String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private <T> T locked(T failure, Supplier<T> work) {
        return ProfileLock.run(directory, failure, work);
    }

    public static String sanitize(String name) {
        if (name == null) return "";
        return name.trim().replaceAll("[\\\\/:*?\"<>|]", "-").replaceAll("\\s+", " ");
    }

    // "My game" and "My_game" are one file, including in stale rename/delete requests.
    private static String key(String name) { return sanitize(name).replace(' ', '_'); }

    private Path path(String name) {
        String stem = key(name);
        if (!ProfileStorage.validName(stem)) throw new IllegalArgumentException("Invalid profile name");
        return directory.resolve(stem + ".profile");
    }

    private void remember(Entry entry) {
        catalog.put(key(entry.name), entry);
    }

    private String marker() throws IOException {
        try {
            return Files.readString(marker);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    private static String label(String stem, ProfileFiles files) {
        JsonObject document = files.primary().document();
        if (document == null) document = files.backup().document();
        if (document != null && document.has("profileName") && document.get("profileName").isJsonPrimitive()) {
            String label = sanitize(document.get("profileName").getAsString());
            if (key(label).equalsIgnoreCase(stem)) return label;
        }
        return stem;
    }

    /** Capture the listing's versions as well. A stale card may not be renamed or deleted. */
    public String scan() {
        if (active != null) throw new IllegalStateException("Cannot replace a live profile catalog");
        return locked(null, () -> {
            try (var files = Files.list(directory)) {
                String selected = marker();
                catalog.clear();
                for (Path file : files.toList()) {
                    var match = GENERATION.matcher(file.getFileName().toString());
                    if (!match.matches()) continue;
                    String stem = match.group(1);
                    if (!stem.equals(key(stem)) || !ProfileStorage.validName(stem) || catalog.containsKey(stem)) continue;
                    // Listing must never promote a stage from an unrelated card.
                    ProfileFiles pair = ProfileFiles.read(path(stem), true);
                    remember(new Entry(label(stem, pair), pair.version(), false));
                }
                if (catalog.isEmpty()) return DEFAULT;
                Entry entry = catalog.get(key(selected == null ? DEFAULT : selected));
                return entry != null ? entry.name : names().getFirst();
            } catch (IOException | java.io.UncheckedIOException failure) {
                LOG.warn("Cannot list legacy profiles in {}", directory, failure);
                return null;
            }
        });
    }

    public Selection read(String requested) {
        if (!ProfileStorage.validName(key(requested))) return null;
        return locked(null, () -> {
            Entry known = catalog.get(key(requested));
            String name = known == null ? sanitize(requested) : known.name;
            ProfileFiles pair = ProfileFiles.loadLocked(path(name), true);
            if (pair.protectedFile() || (pair.primary().document() == null && pair.backup().document() == null)) return null;
            try {
                return new Selection(this, label(key(name), pair), pair, marker());
            } catch (IOException failure) {
                LOG.warn("Cannot read {}", marker, failure);
                return null;
            }
        });
    }

    /** Called after decoding on the owner thread. No module callbacks inside the disk transaction. */
    public boolean activate(Selection selection, boolean recovered, JsonObject outgoing) {
        if (selection == null || selection.owner != this
                || (recovered ? selection.backup() : selection.primary()) == null) return false;
        return locked(false, () -> {
            Entry next = selection.entry;
            if (unchanged(next) == null) return false;
            if (outgoing != null) {
                try {
                    if (isActive(next.name) || !Objects.equals(selection.marker, marker())) return false;
                    // No owner means startup failed. Keep all its generations, even a partial .tmp.
                    if (active != null) {
                        String previous = active.name;
                        if (!publish(outgoing) || !previous.equals(active.name)) return false;
                    }
                    if (!JsonFiles.writeMarker(marker, next.name)) return false;
                } catch (IOException failure) {
                    LOG.warn("Cannot revalidate {}", marker, failure);
                    return false;
                }
            }
            active = new Entry(next.name, next.version, recovered);
            remember(active);
            return true;
        });
    }

    private ProfileFiles unchanged(Entry entry) {
        ProfileFiles files = ProfileFiles.read(path(entry.name), true);
        return files.missing() || files.protectedFile() || !files.version().equals(entry.version) ? null : files;
    }

    public boolean save(JsonObject snapshot) {
        return active != null && locked(false, () -> publish(snapshot));
    }

    private boolean publish(JsonObject snapshot) {
        Path target = path(active.name);
        ProfileFiles files = ProfileFiles.read(target, true);
        if (files.unreadable()) return false;
        if (!active.version.equals(files.version())) {
            String name = freeName("conflict-");
            if (name == null) return false;
            Entry copy = createLocked(name, snapshot, false);
            if (copy == null) return false;
            LOG.warn("Legacy profile {} changed. Local edits saved separately under {}", target, name);
            active = copy;
            return true;
        }
        if (files.protectedFile() || files.missing()) return false;
        JsonObject current = active.recovered ? null : files.primary().document();
        JsonObject document = ProfileDocuments.mergeFlat(current != null ? current : files.backup().document(), snapshot);
        document.addProperty("profileName", active.name);
        var result = JsonFiles.writeProfile(target, document, current != null, null, true);
        if (result.saved() || result.rotated()) {
            // A failed primary move can still have completed the backup rotation.
            var version = new ProfileFiles.Version(result.saved() ? result.digest() : active.version.primary(),
                    result.rotated() ? active.version.primary() : active.version.backup());
            active = new Entry(active.name, version, !result.saved() && active.recovered);
            remember(active);
        }
        return result.saved();
    }

    private String freeName(String prefix) {
        try (var entries = Files.list(directory)) {
            long limit = entries.count() + catalog.size() + 1;
            for (int n = 1; n <= limit; n++) {
                String name = prefix + n;
                if (!catalog.containsKey(name) && ProfileFiles.vacant(path(name))) return name;
            }
        } catch (IOException | java.io.UncheckedIOException failure) {
            LOG.warn("Cannot reserve a name in {}", directory, failure);
        }
        return null;
    }

    public String createNext(JsonObject snapshot) {
        return locked(null, () -> {
            String name = freeName("new-profile");
            if (name == null) return null;
            Entry entry = createLocked(name, snapshot, true);
            if (entry == null) return null;
            active = entry;
            return entry.name;
        });
    }

    /** Exporting under a different name must never overwrite an unseen generation. */
    public boolean create(String name, JsonObject snapshot) {
        String label = sanitize(name);
        return ProfileStorage.validName(label) && locked(false, () -> createLocked(label, snapshot, false) != null);
    }

    private Entry createLocked(String name, JsonObject snapshot, boolean select) {
        Path target = path(name);
        if (catalog.containsKey(key(name)) || !ProfileFiles.vacant(target)) return null;
        JsonObject document = snapshot.deepCopy();
        document.addProperty("profileName", name);
        String digest = JsonFiles.createProfileDigest(target, document);
        if (digest == null) return null;
        if (select && !JsonFiles.writeMarker(marker, name)) {
            JsonFiles.rollbackCreation(target, document);
            return null;
        }
        Entry entry = new Entry(name, new ProfileFiles.Version(digest, null), false);
        remember(entry);
        return entry;
    }

    private boolean selected(Entry entry) throws IOException {
        String selected = marker();
        return key(selected == null ? DEFAULT : selected).equalsIgnoreCase(key(entry.name));
    }

    private static boolean unstaged(Path path) {
        return Files.notExists(JsonFiles.temporary(path)) && Files.notExists(JsonFiles.temporary(JsonFiles.backup(path)));
    }

    public boolean delete(String name) {
        Entry entry = catalog.get(key(name));
        if (entry == null || entry == active || DEFAULT.equalsIgnoreCase(entry.name)) return false;
        return locked(false, () -> {
            Path target = path(entry.name);
            ProfileFiles pair = unchanged(entry);
            if (pair == null || !unstaged(target)) return false;
            try {
                if (selected(entry)) return false;
                // Remove the last readable generation last, even if the primary was corrupt.
                Path backup = JsonFiles.backup(target);
                boolean recovered = pair.primary().document() == null;
                Files.deleteIfExists(recovered ? target : backup);
                Files.deleteIfExists(recovered ? backup : target);
                catalog.remove(key(entry.name));
                return true;
            } catch (IOException failure) {
                LOG.warn("Could not delete {}", target, failure);
                return false;
            }
        });
    }

    public boolean rename(String oldName, String newName) {
        Entry entry = catalog.get(key(oldName));
        String name = sanitize(newName);
        if (entry == null || !ProfileStorage.validName(name) || catalog.containsKey(key(name))) return false;
        return locked(false, () -> {
            Path from = path(entry.name);
            Path to = path(name);
            ProfileFiles files = unchanged(entry);
            if (files == null || entry.recovered || files.primary().document() == null
                    || !unstaged(from) || !ProfileFiles.vacant(to)) return false;
            JsonObject document = files.primary().document();
            document.addProperty("profileName", name);
            boolean created = false;
            boolean movedBackup = false;
            boolean wroteMarker = false;
            try {
                boolean selected = selected(entry);
                if (selected && entry != active) return false;
                String digest = JsonFiles.createProfileDigest(to, document);
                if (digest == null) return false;
                created = true;
                if (files.backup().status() != JsonFiles.Status.MISSING) {
                    Files.move(JsonFiles.backup(from), JsonFiles.backup(to));
                    movedBackup = true;
                }
                if (selected) {
                    if (!JsonFiles.writeMarker(marker, name)) throw new IOException("Could not update " + marker);
                    wroteMarker = true;
                }
                Files.delete(from);
                Entry renamed = new Entry(name, new ProfileFiles.Version(digest, entry.version.backup()), false);
                catalog.remove(key(entry.name));
                remember(renamed);
                if (entry == active) active = renamed;
                return true;
            } catch (IOException failure) {
                try {
                    if (movedBackup) Files.move(JsonFiles.backup(to), JsonFiles.backup(from));
                    if (created && (!wroteMarker || JsonFiles.writeMarker(marker, entry.name))) {
                        JsonFiles.rollbackCreation(to, document);
                    }
                } catch (IOException rollback) {
                    failure.addSuppressed(rollback);
                }
                LOG.warn("Could not rename {} to {}", from, to, failure);
                return false;
            }
        });
    }
}
