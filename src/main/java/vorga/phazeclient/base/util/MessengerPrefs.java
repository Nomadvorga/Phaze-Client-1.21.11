package vorga.phazeclient.base.util;

import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.config.JsonFiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class MessengerPrefs {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    public static final int NOTE_MAX = 64;
    private static final int MAX_NOTES = 500;
    private static final class Holder {
        private static final MessengerPrefs INSTANCE = new MessengerPrefs(file());
    }

    private final Path path;
    private boolean verifiedPrimary;
    private boolean readOnly;

    private final Map<String, String> notes = new ConcurrentHashMap<>();
    private static final int MAX_HIDDEN_POINTS = 2_000;
    private final Set<Long> hiddenPoints = ConcurrentHashMap.newKeySet();
    private volatile int hiddenVersion;
    private volatile boolean toasts = true;
    private volatile boolean friendOnlineToasts = true;
    private volatile boolean doNotDisturb;
    private volatile boolean highlightTeammates = true;

    MessengerPrefs(Path path) {
        this.path = path;
        Path backup = JsonFiles.backup(path);
        if (Files.notExists(path) && Files.notExists(backup)) return;
        verifiedPrimary = load(path);
        if (verifiedPrimary) return;
        if (load(backup)) {
            LOG.warn("Restored messenger preferences from {}", backup);
        } else {
            readOnly = true;
            LOG.warn("Could not restore messenger preferences. Keeping {} and its backup intact, changes are temporary", path);
        }
    }

    public static MessengerPrefs get() {
        return Holder.INSTANCE;
    }

    public boolean toasts() {
        return toasts;
    }

    public boolean friendOnlineToasts() {
        return friendOnlineToasts;
    }

    public boolean doNotDisturb() {
        return doNotDisturb;
    }

    public boolean highlightTeammates() {
        return highlightTeammates;
    }

    public void setToasts(boolean value) {
        toasts = value;
        save();
    }

    public void setFriendOnlineToasts(boolean value) {
        friendOnlineToasts = value;
        save();
    }

    public void setDoNotDisturb(boolean value) {
        doNotDisturb = value;
        save();
    }

    public void setHighlightTeammates(boolean value) {
        highlightTeammates = value;
        save();
    }

    public boolean isPointHidden(long messageId) {
        return hiddenPoints.contains(messageId);
    }

    public int hiddenVersion() {
        return hiddenVersion;
    }

    public void setPointHidden(long messageId, boolean hidden) {
        if (messageId <= 0L) return;
        boolean changed = hidden ? hiddenPoints.add(messageId) : hiddenPoints.remove(messageId);
        if (!changed) return;
        while (hiddenPoints.size() > MAX_HIDDEN_POINTS) {
            hiddenPoints.stream().min(Long::compare).ifPresent(hiddenPoints::remove);
        }
        hiddenVersion++;
        save();
    }

    public String note(String userId) {
        return userId == null ? "" : notes.getOrDefault(userId, "");
    }

    public void setNote(String userId, String note) {
        if (userId == null || !userId.matches("[0-9a-f]{32}")) return;
        String clean = note == null ? "" : note.replaceAll("\\p{Cntrl}", " ").strip();
        if (clean.codePointCount(0, clean.length()) > NOTE_MAX) {
            clean = clean.substring(0, clean.offsetByCodePoints(0, NOTE_MAX));
        }
        if (clean.isEmpty()) notes.remove(userId);
        else if (notes.size() < MAX_NOTES || notes.containsKey(userId)) notes.put(userId, clean);
        save();
    }

    private boolean load(Path source) {
        try {
            JsonObject root = JsonFiles.read(source);
            if (root == null) return false;
            boolean showToasts = flag(root, "toasts", true);
            boolean online = flag(root, "friendOnlineToasts", true);
            boolean quiet = flag(root, "doNotDisturb", false);
            boolean highlight = flag(root, "highlightTeammates", true);
            Map<String, String> savedNotes = new HashMap<>();
            Set<Long> savedHidden = new HashSet<>();
            if (root.has("notes")) {
                for (var entry : root.getAsJsonObject("notes").entrySet()) {
                    if (!entry.getKey().matches("[0-9a-f]{32}") || !entry.getValue().isJsonPrimitive()
                            || !entry.getValue().getAsJsonPrimitive().isString() || savedNotes.size() >= MAX_NOTES) {
                        throw new IllegalArgumentException("Invalid messenger note");
                    }
                    String value = entry.getValue().getAsString();
                    if (value.isBlank() || value.length() > NOTE_MAX * 2) throw new IllegalArgumentException("Invalid note length");
                    savedNotes.put(entry.getKey(), value);
                }
            }
            if (root.has("hiddenPoints")) {
                for (JsonElement entry : root.getAsJsonArray("hiddenPoints")) {
                    if (savedHidden.size() >= MAX_HIDDEN_POINTS || !entry.isJsonPrimitive()
                            || !entry.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Invalid hidden point");
                    long id = entry.getAsBigDecimal().longValueExact();
                    if (id <= 0L) throw new IllegalArgumentException("Invalid hidden point ID");
                    savedHidden.add(id);
                }
            }
            toasts = showToasts;
            friendOnlineToasts = online;
            doNotDisturb = quiet;
            highlightTeammates = highlight;
            notes.putAll(savedNotes);
            hiddenPoints.addAll(savedHidden);
            return true;
        } catch (RuntimeException corrupt) {
            LOG.warn("Invalid messenger preferences in {}", source, corrupt);
            return false;
        }
    }

    private static boolean flag(JsonObject root, String key, boolean fallback) {
        if (!root.has(key)) return fallback;
        JsonElement setting = root.get(key);
        if (!setting.isJsonPrimitive() || !setting.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Invalid messenger preference " + key);
        }
        return setting.getAsBoolean();
    }

    private synchronized void save() {
        if (readOnly) return;
        JsonObject root = new JsonObject();
        root.addProperty("toasts", toasts);
        root.addProperty("friendOnlineToasts", friendOnlineToasts);
        root.addProperty("doNotDisturb", doNotDisturb);
        root.addProperty("highlightTeammates", highlightTeammates);
        JsonObject noteObject = new JsonObject();
        notes.forEach(noteObject::addProperty);
        root.add("notes", noteObject);
        com.google.gson.JsonArray hidden = new com.google.gson.JsonArray();
        hiddenPoints.forEach(hidden::add);
        root.add("hiddenPoints", hidden);
        if (JsonFiles.write(path, root, verifiedPrimary && Files.isRegularFile(path))) verifiedPrimary = true;
    }

    private static Path file() {
        MinecraftClient client = MinecraftClient.getInstance();
        Path runDir = client != null ? client.runDirectory.toPath() : Path.of(".");
        return runDir.resolve("Phaze").resolve("files").resolve("messenger.json");
    }
}
