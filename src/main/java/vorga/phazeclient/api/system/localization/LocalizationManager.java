package vorga.phazeclient.api.system.localization;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Bundled client strings. Minecraft and its resource packs can use a different language. */
public final class LocalizationManager {
    public static final String ENGLISH = "English";
    public static final String RUSSIAN = "Русский";

    private static final Logger LOG = LoggerFactory.getLogger("PhazeLocalization");
    private static final LocalizationManager INSTANCE = new LocalizationManager(load("en_us"), load("ru_ru"));

    private final Map<String, String> english;
    private final Map<String, String> russian;
    private final Map<String, String> russianByLabel;
    private volatile String active = ENGLISH;

    LocalizationManager(Map<String, String> english, Map<String, String> russian) {
        this.english = Map.copyOf(english);
        this.russian = Map.copyOf(russian);
        Map<String, String> labels = new HashMap<>();
        // Existing modules pass English labels to Lang.translate. Index them once, outside rendering.
        this.english.forEach((key, label) -> {
            if (!key.startsWith("setting.")) return;
            String translation = this.russian.getOrDefault(key, label);
            String previous = labels.putIfAbsent(label, translation);
            if (previous != null && !previous.equals(translation)) {
                // An ambiguous legacy label has no context. Never let map iteration choose its meaning.
                labels.put(label, label);
                LOG.warn("Ambiguous English setting label '{}' at {}", label, key);
            }
        });
        russianByLabel = Map.copyOf(labels);
    }

    public static LocalizationManager getInstance() {
        return INSTANCE;
    }

    public void setActive(String locale) {
        active = RUSSIAN.equals(locale) ? RUSSIAN : ENGLISH;
    }

    public String getActive() {
        return active;
    }

    public String get(String key) {
        return getOrDefault(key, key);
    }

    /** The default catalog is the schema. Registration is independent of the active locale. */
    public boolean hasKey(String key) {
        return key != null && english.containsKey(key);
    }

    /** Shared option keys must match the exact token, including case and punctuation. */
    public boolean matchesEnglish(String key, String token) {
        return key != null && token != null && token.equals(english.get(key));
    }

    /** Resolve an explicit resource ID, falling back to the authored label if the catalog is incomplete. */
    public String getOrDefault(String key, String fallback) {
        if (key == null) return fallback;
        if (RUSSIAN.equals(active)) {
            String value = russian.get(key);
            if (value != null) return value;
        }
        return english.getOrDefault(key, fallback);
    }

    /** Compatibility with English text from existing settings. New callers can use get with a stable ID. */
    public String translate(String label) {
        if (label == null || label.isEmpty() || !RUSSIAN.equals(active)) return label;
        return russianByLabel.getOrDefault(label, label);
    }

    private static Map<String, String> load(String locale) {
        try {
            return readCatalog(locale);
        } catch (IOException | IllegalStateException e) {
            LOG.error("Cannot read bundled Phaze translations for {}", locale, e);
            return Map.of();
        }
    }

    static Map<String, String> readCatalog(String locale) throws IOException {
        // Keep client-only item.minecraft.* fallbacks out of vanilla's global lang/<locale>.json.
        String path = "/assets/phaze/lang/client/" + locale + ".json";
        try (InputStream stream = LocalizationManager.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("Missing translation resource " + path);
            try (JsonReader reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                return readEntries(reader);
            }
        }
    }

    static Map<String, String> readEntries(JsonReader reader) throws IOException {
        reader.setStrictness(Strictness.STRICT);
        Map<String, String> entries = new HashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String id = reader.nextName();
            if (id.isBlank() || reader.peek() != JsonToken.STRING) {
                throw new IOException("Invalid translation entry at " + reader.getPath());
            }
            if (entries.putIfAbsent(id, reader.nextString()) != null) {
                throw new IOException("Duplicate translation ID " + id);
            }
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Unexpected data after translations");
        return entries;
    }
}
