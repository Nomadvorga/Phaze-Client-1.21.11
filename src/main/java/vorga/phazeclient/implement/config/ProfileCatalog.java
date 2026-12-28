package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/** The menu draws one immutable directory snapshot. Only the writer touches metadata or directory entries. */
public final class ProfileCatalog {
    public record Snapshot(List<String> names, Map<String, ConfigMetadata> metadata) {}

    private final ConfigMetadata.Cache metadata = new ConfigMetadata.Cache();
    private final Executor writer;
    private final Supplier<String[]> names;
    private final Function<String, Path> path;
    private Snapshot snapshot = new Snapshot(List.of(), Map.of());
    private volatile long generation;
    private long nextRefresh;
    private boolean reading;

    ProfileCatalog(Executor writer, Supplier<String[]> names, Function<String, Path> path) {
        this.writer = writer;
        this.names = names;
        this.path = path;
    }

    synchronized void invalidate() {
        generation++;
        nextRefresh = 0;
    }

    synchronized Snapshot current(boolean refresh) {
        long now = System.nanoTime();
        if (refresh && !reading && (nextRefresh == 0 || now - nextRefresh >= 0)) {
            reading = true;
            nextRefresh = now + 1_000_000_000L;
            long expected = generation;
            try {
                writer.execute(() -> read(expected));
            } catch (RuntimeException failure) {
                reading = false;
                LoggerFactory.getLogger(ProfileCatalog.class).warn("Could not queue profile listing", failure);
            }
        }
        return snapshot;
    }

    private void read(long expected) {
        try {
            // Directory scans share the writer with saves. Drop obsolete work between files.
            if (expected != generation) return;
            List<String> entries = List.of(names.get());
            Map<String, ConfigMetadata> cards = new LinkedHashMap<>();
            for (String name : entries) {
                if (expected != generation) return;
                cards.put(name, metadata.read(path.apply(name)));
            }
            Snapshot updated = new Snapshot(entries, Map.copyOf(cards));
            synchronized (this) {
                if (expected == generation && !updated.equals(snapshot)) snapshot = updated;
            }
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(ProfileCatalog.class).warn("Could not read profile listing", failure);
        } finally {
            synchronized (this) {
                reading = false;
            }
        }
    }
}
