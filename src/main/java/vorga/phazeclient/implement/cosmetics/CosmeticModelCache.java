package vorga.phazeclient.implement.cosmetics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** The render thread owns installed models. Workers receive only the immutable version. */
final class CosmeticModelCache<T> {
    record Version(CosmeticsState.CosmeticEntry entry, FileTime modified, long size, Object fileKey) {
        static Version read(CosmeticsState.CosmeticEntry entry) throws IOException {
            var attributes = Files.readAttributes(entry.file(), BasicFileAttributes.class);
            if (!attributes.isRegularFile()) throw new IOException("Expected a model file: " + entry.file());
            return new Version(entry, attributes.lastModifiedTime(), attributes.size(), attributes.fileKey());
        }
    }
    private record Installed<T>(Version version, T model) { }
    private final Map<String, Installed<T>> installed = new HashMap<>();
    private final Set<String> failed = new HashSet<>();
    private final Consumer<T> release;
    private long generation;

    /** Every change to resident models, including cold uploads that retire nothing. */
    long generation() { return generation; }

    CosmeticModelCache(Consumer<T> release) { this.release = release; }

    T get(String id) {
        var cached = installed.get(id);
        return cached == null ? null : cached.model;
    }

    Version version(String id) {
        var cached = installed.get(id);
        return cached == null ? null : cached.version;
    }

    boolean failed(String id) { return failed.contains(id); }
    void fail(String id) { failed.add(id); }

    /** Publish only a completely uploaded replacement, retaining the old one if preparation fails. */
    boolean install(Version version, T model) {
        String id = version.entry.name();
        var old = installed.put(id, new Installed<>(version, model));
        generation++;
        failed.remove(id);
        if (old == null) return false;
        release.accept(old.model);
        return true;
    }

    boolean refresh(Predicate<String> present) {
        failed.clear();
        return installed.entrySet().removeIf(entry -> {
            if (present.test(entry.getKey())) return false;
            generation++;
            release.accept(entry.getValue().model);
            return true;
        });
    }

    void clear() { refresh(ignored -> false); }
}
