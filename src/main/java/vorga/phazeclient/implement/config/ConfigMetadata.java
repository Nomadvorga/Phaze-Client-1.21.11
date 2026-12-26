package vorga.phazeclient.implement.config;

import com.google.gson.stream.JsonReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashMap;

/** Display-only data. Saving and validating profiles always uses the actual file contents. */
public record ConfigMetadata(long size, long modified, boolean imported) {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigMetadata.class);
    private static final ConfigMetadata MISSING = new ConfigMetadata(-1, 0, false);

    public boolean exists() {
        return size >= 0;
    }

    static final class Cache {
        private static final int MAX_ENTRIES = 512;
        private final LinkedHashMap<Path, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);

        private record Entry(FileTime modified, FileTime created, ConfigMetadata data) {}

        ConfigMetadata read(Path path) {
            try {
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class);
                if (!attrs.isRegularFile()) return MISSING;
                Entry prior = entries.get(path);
                if (prior != null && prior.modified.equals(attrs.lastModifiedTime())
                        && prior.created.equals(attrs.creationTime()) && prior.data.size == attrs.size()) return prior.data;
                ConfigMetadata result = new ConfigMetadata(attrs.size(), attrs.lastModifiedTime().toMillis(), readImported(path));
                entries.put(path, new Entry(attrs.lastModifiedTime(), attrs.creationTime(), result));
                if (entries.size() > MAX_ENTRIES) entries.pollFirstEntry();
                return result;
            } catch (NoSuchFileException absent) {
                entries.remove(path);
                return MISSING;
            } catch (IOException ex) {
                LOG.warn("Could not read metadata for {}", path, ex);
                return MISSING;
            }
        }

        void invalidate(Path path) {
            entries.remove(path);
        }
    }

    private static boolean readImported(Path path) {
        try (JsonReader reader = JsonFiles.GSON.newJsonReader(Files.newBufferedReader(path))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if ("imported".equals(reader.nextName())) {
                    return switch (reader.peek()) {
                        case BOOLEAN -> reader.nextBoolean();
                        case STRING -> Boolean.parseBoolean(reader.nextString());
                        default -> false;
                    };
                }
                reader.skipValue();
            }
        } catch (IOException | IllegalStateException ex) {
            LOG.debug("Could not read profile source from {}", path, ex);
        }
        return false;
    }
}
