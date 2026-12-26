package vorga.phazeclient.implement.waypoints;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonWriter;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.ChatWorld;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

public final class WaypointStore {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeWaypoints");
    public static final int MAX_PER_WORLD = 100;
    public static final int NAME_MAX = 32;
    public static final double COORD_LIMIT = 30_000_000.0D;
    public static final double Y_LIMIT = 4_096.0D;
    private static final int MAX_WORLDS = 256;
    // A full store can encode 25,600 points, including escaped names and 81-byte dimension IDs.
    static final long MAX_FILE_BYTES = 16L * 1024L * 1024L;
    private static final Pattern WORLD_KEY = Pattern.compile("(?:sp-)?[0-9a-f]{64}");
    private static final Pattern DIMENSION = Pattern.compile("[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,48}");
    private static final WaypointStore INSTANCE = new WaypointStore();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Phaze-Waypoints-Writer");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, List<Waypoint>> worlds = new LinkedHashMap<>();
    private Path file;
    private boolean readOnly;
    private boolean dirty;
    private boolean writeScheduled;
    private volatile int version;
    private long lastId;
    private volatile boolean loaded;
    private WeakReference<MinecraftServer> cachedServer = new WeakReference<>(null);
    private final Set<String> inheritedWorlds = new LinkedHashSet<>();
    private final Set<String> sharedReadOnly = new HashSet<>();
    private String cachedLevelKey;

    private WaypointStore() {
    }

    WaypointStore(Path file) {
        this.file = file;
        ensureLoaded();
    }

    public static WaypointStore get() {
        if (!INSTANCE.loaded) INSTANCE.ensureLoaded();
        return INSTANCE;
    }

    public int version() {
        return version;
    }

    public static String currentWorldKey() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) return null;
        String server = ChatWorld.worldKey();
        if (server != null) return server;
        return get().singleplayerKey(client);
    }

    public static boolean isValidWorldKey(String key) {
        return key != null && WORLD_KEY.matcher(key).matches();
    }

    public static boolean isValidDimension(String dimension) {
        return dimension != null && DIMENSION.matcher(dimension).matches();
    }

    public synchronized List<Waypoint> list(String worldKey) {
        List<Waypoint> list = worldKey == null ? null : worlds.get(worldKey);
        return list == null ? List.of() : List.copyOf(list);
    }

    public synchronized Waypoint find(String worldKey, long id) {
        List<Waypoint> list = worldKey == null ? null : worlds.get(worldKey);
        if (list == null || id == 0L) return null;
        for (Waypoint waypoint : list) if (waypoint.id() == id) return waypoint;
        return null;
    }

    public synchronized Waypoint findByMessage(String worldKey, long messageId) {
        List<Waypoint> list = worldKey == null ? null : worlds.get(worldKey);
        if (list == null || messageId == 0L) return null;
        for (Waypoint waypoint : list) if (waypoint.messageId() == messageId) return waypoint;
        return null;
    }

    public enum Result {
        OK, READ_ONLY, INVALID_WORLD, INVALID_POINT, MISSING, WORLD_LIMIT, POINT_LIMIT
    }

    private Result writable(String worldKey) {
        if (!isValidWorldKey(worldKey)) return Result.INVALID_WORLD;
        if (readOnly || sharedReadOnly.contains(worldKey)) return Result.READ_ONLY;
        return Result.OK;
    }

    public synchronized Result canAdd(String worldKey) {
        Result access = writable(worldKey);
        if (access != Result.OK) return access;
        List<Waypoint> list = worlds.get(worldKey);
        if (list == null) return worlds.size() >= MAX_WORLDS ? Result.WORLD_LIMIT : Result.OK;
        return list.size() >= MAX_PER_WORLD ? Result.POINT_LIMIT : Result.OK;
    }

    public synchronized boolean isFull(String worldKey) {
        return canAdd(worldKey) != Result.OK;
    }

    public synchronized Waypoint put(String worldKey, Waypoint candidate) {
        if (writable(worldKey) != Result.OK) return null;
        Waypoint clean = sanitize(candidate);
        if (clean == null) return null;
        return putClean(worldKey, clean);
    }

    /** Commit an editor action under one lock, including a cross-world move. */
    public synchronized Result edit(String originalWorld, String worldKey, Waypoint candidate) {
        Result access = writable(worldKey);
        if (access != Result.OK) return access;
        Waypoint clean = sanitize(candidate);
        if (clean == null) return Result.INVALID_POINT;
        if (clean.id() != 0L) {
            Result source = writable(originalWorld);
            if (source != Result.OK) return source;
            if (find(originalWorld, clean.id()) == null) return Result.MISSING;
            if (worldKey.equals(originalWorld)) {
                putClean(worldKey, clean);
                return Result.OK;
            }
        }
        Result capacity = canAdd(worldKey);
        if (capacity != Result.OK) return capacity;
        putClean(worldKey, clean.withId(0L));
        if (clean.id() != 0L) remove(originalWorld, clean.id());
        return Result.OK;
    }

    private Waypoint putClean(String worldKey, Waypoint clean) {
        List<Waypoint> list = worlds.get(worldKey);
        if (list == null) {
            if (worlds.size() >= MAX_WORLDS) return null;
            list = new ArrayList<>();
            worlds.put(worldKey, list);
        }
        if (clean.id() != 0L) {
            for (int index = 0; index < list.size(); index++) {
                if (list.get(index).id() == clean.id()) {
                    list.set(index, clean);
                    changed();
                    return clean;
                }
            }
        }
        if (list.size() >= MAX_PER_WORLD) return null;
        Waypoint added = clean.withId(nextId(worldKey));
        list.add(added);
        changed();
        return added;
    }

    /** Reject stale drags, including a point removed or edited since the mouse press. */
    public synchronized boolean move(String worldKey, Waypoint source, double x, double y, double z) {
        if (source == null || !source.equals(find(worldKey, source.id()))) return false;
        return put(worldKey, new Waypoint(source.id(), source.name(), source.dimension(), x, y, z, source.color(),
                source.showText(), source.highlight(), source.showBeam(), source.showDistance(),
                source.createdAt(), source.messageId())) != null;
    }

    public void remove(String worldKey, long id) {
        delete(worldKey, id);
    }

    public synchronized Result delete(String worldKey, long id) {
        Result access = writable(worldKey);
        if (access != Result.OK) return access;
        List<Waypoint> list = worlds.get(worldKey);
        if (list == null || !list.removeIf(waypoint -> waypoint.id() == id)) return Result.MISSING;
        // A deliberately empty migrated world must not inherit the old points again on restart.
        if (list.isEmpty() && !inheritedWorlds.contains(worldKey)) worlds.remove(worldKey);
        changed();
        return Result.OK;
    }

    public static Waypoint sanitize(Waypoint waypoint) {
        if (waypoint == null || !isValidDimension(waypoint.dimension())) return null;
        if (!Double.isFinite(waypoint.x()) || !Double.isFinite(waypoint.y()) || !Double.isFinite(waypoint.z())) return null;
        return new Waypoint(Math.max(0L, waypoint.id()), cleanName(waypoint.name()), waypoint.dimension(),
                coordinate(waypoint.x(), COORD_LIMIT), coordinate(waypoint.y(), Y_LIMIT), coordinate(waypoint.z(), COORD_LIMIT),
                0xFF000000 | (waypoint.color() & 0x00FFFFFF),
                waypoint.showText(), waypoint.highlight(), waypoint.showBeam(), waypoint.showDistance(),
                Math.max(0L, waypoint.createdAt()), Math.max(0L, waypoint.messageId()));
    }

    public static String cleanName(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder();
        int count = 0;
        boolean space = false;
        for (int index = 0; index < name.length() && count < NAME_MAX; ) {
            int codePoint = name.codePointAt(index);
            index += Character.charCount(codePoint);
            if (codePoint == '\u00A7' || Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.FORMAT) continue;
            if (Character.isWhitespace(codePoint)) {
                space = out.length() > 0;
                continue;
            }
            if (space) {
                out.append(' ');
                count++;
                space = false;
                if (count >= NAME_MAX) break;
            }
            out.appendCodePoint(codePoint);
            count++;
        }
        return out.toString().strip();
    }

    private static double coordinate(double value, double limit) {
        double clamped = Math.max(-limit, Math.min(limit, value));
        return Math.round(clamped * 100.0D) / 100.0D;
    }

    private long nextId(String worldKey) {
        if (lastId == Long.MAX_VALUE) {
            long candidate = System.currentTimeMillis();
            while (find(worldKey, candidate) != null) candidate++;
            return candidate;
        }
        lastId = Math.max(lastId + 1L, System.currentTimeMillis());
        return lastId;
    }

    private void changed() {
        version++;
        dirty = true;
        if (!writeScheduled) {
            writeScheduled = true;
            WRITER.execute(this::flush);
        }
    }

    private String singleplayerKey(MinecraftClient client) {
        MinecraftServer server = client.getServer();
        if (server == null) return null;
        if (cachedServer.get() == server) return cachedLevelKey;
        String key = singleplayerKey(server.getSavePath(WorldSavePath.ROOT), server.getSaveProperties().getLevelName());
        cachedServer = new WeakReference<>(server);
        return key;
    }

    synchronized String singleplayerKey(Path saveRoot, String displayName) {
        Path directory = saveRoot.normalize().getFileName();
        if (directory == null) return null;
        cachedLevelKey = worldHash("phaze-world-v2:" + directory);
        String legacyKey = displayName == null ? null : worldHash("phaze-world-v1:" + displayName);
        List<Waypoint> legacy = worlds.get(legacyKey);
        if (legacy != null && !worlds.containsKey(cachedLevelKey)) {
            // The old display-name key can represent several saves. Never consume it during migration.
            if (worlds.size() >= MAX_WORLDS || readOnly) {
                LOG.warn("Waypoint store cannot migrate this world. Showing shared waypoints read-only");
                sharedReadOnly.add(legacyKey);
                cachedLevelKey = legacyKey;
            } else {
                inheritedWorlds.add(cachedLevelKey);
                worlds.put(cachedLevelKey, new ArrayList<>(legacy));
                changed();
            }
        }
        return cachedLevelKey;
    }

    static String worldHash(String identity) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return "sp-" + HexFormat.of().formatHex(digest.digest(identity.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private synchronized void ensureLoaded() {
        if (loaded) return;
        if (file == null) file = file();
        try {
            if (Files.notExists(file)) return;
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_FILE_BYTES) {
                throw new IOException("Waypoints file is not a supported size or type");
            }
            try (var reader = Files.newBufferedReader(file)) {
                JsonObject document = JsonParser.parseReader(reader).getAsJsonObject();
                if (document.has("format") && document.get("format").getAsInt() != 1) {
                    throw new IOException("Unknown waypoint format");
                }
                loadWorlds(document.getAsJsonObject("worlds"));
                // Remember migration even if the player later renames the world and deletes its last point.
                if (document.has("migrated")) {
                    for (JsonElement element : document.getAsJsonArray("migrated")) {
                        String key = element.getAsString();
                        if (!worlds.containsKey(key) || !key.startsWith("sp-")) {
                            throw new IOException("Invalid migrated world reference");
                        }
                        inheritedWorlds.add(key);
                    }
                }
            }
            version++;
        } catch (IOException | RuntimeException corrupt) {
            readOnly = true;
            LOG.warn("Keeping unreadable waypoints file intact at {}", file, corrupt);
        } finally {
            loaded = true;
        }
    }

    private void loadWorlds(JsonObject saved) throws IOException {
        if (saved == null || saved.size() > MAX_WORLDS) throw new IOException("Invalid number of worlds");
        for (Map.Entry<String, JsonElement> world : saved.entrySet()) {
            if (!isValidWorldKey(world.getKey()) || !world.getValue().isJsonArray()) {
                readOnly = true;
                continue;
            }
            List<Waypoint> list = new ArrayList<>();
            for (JsonElement element : world.getValue().getAsJsonArray()) {
                if (list.size() >= MAX_PER_WORLD) {
                    readOnly = true;
                    break;
                }
                Waypoint waypoint = element.isJsonObject() ? read(element.getAsJsonObject()) : null;
                if (waypoint == null || waypoint.id() == 0L) {
                    readOnly = true;
                    continue;
                }
                boolean duplicate = false;
                for (Waypoint existing : list) duplicate |= existing.id() == waypoint.id();
                if (duplicate) {
                    readOnly = true;
                    continue;
                }
                list.add(waypoint);
                lastId = Math.max(lastId, waypoint.id());
            }
            if (!list.isEmpty() || world.getKey().startsWith("sp-")) worlds.put(world.getKey(), list);
        }
        if (readOnly) LOG.warn("Skipped invalid waypoint entries. Keeping {} read-only", file);
    }

    private static Waypoint read(JsonObject object) {
        try {
            return sanitize(new Waypoint(object.get("id").getAsLong(), object.get("name").getAsString(),
                    object.get("dimension").getAsString(), object.get("x").getAsDouble(), object.get("y").getAsDouble(),
                    object.get("z").getAsDouble(), object.get("color").getAsInt(),
                    flag(object, "text"), flag(object, "highlight"), flag(object, "beam"), flag(object, "distance"),
                    object.has("created") ? object.get("created").getAsLong() : 0L,
                    object.has("message") ? object.get("message").getAsLong() : 0L));
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static boolean flag(JsonObject object, String key) {
        return !object.has(key) || !object.get(key).isJsonPrimitive() || object.get(key).getAsBoolean();
    }

    /** Wait for earlier writer tasks at client shutdown. Do not initialize storage for unused waypoints. */
    public static void flushPending() {
        if (INSTANCE.loaded) INSTANCE.awaitPending();
    }

    void awaitPending() {
        try {
            // Also retry a failed last write, without letting an older snapshot overwrite a newer one.
            WRITER.submit(this::flush).get(5L, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted waiting for waypoints to be saved", interrupted);
        } catch (ExecutionException | TimeoutException failure) {
            LOG.warn("Could not finish saving waypoints at shutdown", failure);
        }
    }

    private void flush() {
        Map<String, List<Waypoint>> snapshot;
        List<String> migrated;
        synchronized (this) {
            writeScheduled = false;
            if (!dirty) return;
            dirty = false;
            migrated = List.copyOf(inheritedWorlds);
            snapshot = new LinkedHashMap<>(worlds.size());
            worlds.forEach((key, points) -> snapshot.put(key, List.copyOf(points)));
        }
        // Waypoint is immutable. Keep JSON encoding and disk access outside the client thread and lock.
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (JsonWriter writer = new JsonWriter(Files.newBufferedWriter(temp))) {
                writer.beginObject().name("format").value(1).name("worlds").beginObject();
                for (var world : snapshot.entrySet()) {
                    writer.name(world.getKey()).beginArray();
                    for (Waypoint point : world.getValue()) write(writer, point);
                    writer.endArray();
                }
                writer.endObject();
                if (!migrated.isEmpty()) {
                    writer.name("migrated").beginArray();
                    for (String key : migrated) writer.value(key);
                    writer.endArray();
                }
                writer.endObject();
            }
            if (Files.size(temp) > MAX_FILE_BYTES) throw new IOException("Waypoint snapshot exceeds the read limit");
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException failed) {
            synchronized (this) {
                dirty = true;
            }
            LOG.warn("Waypoints could not be saved to {}", file, failed);
        }
    }

    private static void write(JsonWriter writer, Waypoint point) throws IOException {
        writer.beginObject();
        writer.name("id").value(point.id());
        writer.name("name").value(point.name());
        writer.name("dimension").value(point.dimension());
        writer.name("x").value(point.x());
        writer.name("y").value(point.y());
        writer.name("z").value(point.z());
        writer.name("color").value(point.color());
        writer.name("text").value(point.showText());
        writer.name("highlight").value(point.highlight());
        writer.name("beam").value(point.showBeam());
        writer.name("distance").value(point.showDistance());
        writer.name("created").value(point.createdAt());
        if (point.messageId() != 0L) writer.name("message").value(point.messageId());
        writer.endObject();
    }

    private static Path file() {
        MinecraftClient client = MinecraftClient.getInstance();
        Path runDir = client != null ? client.runDirectory.toPath() : Path.of(".");
        return runDir.resolve("Phaze").resolve("files").resolve("waypoints.json");
    }

    public synchronized List<Waypoint> snapshot(String worldKey, String dimension) {
        List<Waypoint> list = worldKey == null ? null : worlds.get(worldKey);
        if (list == null || dimension == null) return Collections.emptyList();
        List<Waypoint> matching = new ArrayList<>(list.size());
        for (Waypoint waypoint : list) if (dimension.equals(waypoint.dimension())) matching.add(waypoint);
        return matching;
    }
}
