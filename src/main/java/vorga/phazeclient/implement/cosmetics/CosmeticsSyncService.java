package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.base.util.PhazeEventService;
import vorga.phazeclient.base.util.RemoteRulesService;
import vorga.phazeclient.base.util.WorkerShutdown;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

public final class CosmeticsSyncService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeCosmeticsSync");
    private static final CosmeticsSyncService INSTANCE = new CosmeticsSyncService();
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int MAX_QUERY_PLAYERS = 200;
    private static final int MAX_CACHED_PLAYERS = 4096;
    private static final long ROSTER_CHECK_MS = 200L;
    private static final long BATCH_WINDOW_MS = 150L;
    private static final long MIN_QUERY_INTERVAL_MS = 5_000L;
    private static final long LIVE_STALE_MS = 30_000L;
    private static final long OFFLINE_STALE_MS = 6_000L;
    private static final long FAILURE_BACKOFF_MIN_MS = 5_000L;
    private static final long FAILURE_BACKOFF_MAX_MS = 2L * 60L * 1000L;
    private static final long RATE_LIMITED_BACKOFF_MS = 65_000L;

    private final ExecutorService io = Executors.newFixedThreadPool(2,
            Thread.ofVirtual().name("phaze-cosmetics-sync-", 1).factory());
    private final Map<UUID, RemoteCosmetic> states = new ConcurrentHashMap<>();
    private final Map<UUID, Long> confirmedAt = new ConcurrentHashMap<>();
    private final LinkedHashMap<UUID, Publication> publishedPayloads = new LinkedHashMap<>();
    private volatile Future<?> queryTask;
    private int cacheEpoch;
    private String watchId;
    private long sequence;
    private Set<UUID> watched = Set.of();
    private boolean watchUncertain;
    private final long watchRefreshMs = java.util.concurrent.ThreadLocalRandom.current().nextLong(75_000, 90_001);
    private boolean cacheChanged;

    private volatile Future<?> publicationTask;
    private long session;
    private long publishRetryMs = 500L;
    private volatile long nextPublishAllowedMs;
    private volatile long publishAfterMs = Long.MAX_VALUE;
    private UUID localPlayerUuid;
    private long lastRosterCheckMs;
    private long pendingSinceMs;
    private volatile long nextQueryAllowedMs;
    private volatile long failureBackoffMs = FAILURE_BACKOFF_MIN_MS;

    private CosmeticsSyncService() {
    }

    public static CosmeticsSyncService getInstance() {
        return INSTANCE;
    }

    public void stop() {
        synchronized (this) {
            if (io.isShutdown()) return;
            cancelSession();
            WorkerShutdown.cancel(io);
            watchId = null;
            watched = Set.of();
            states.clear();
            confirmedAt.clear();
            publishedPayloads.clear();
            publishAfterMs = Long.MAX_VALUE;
        }
        WorkerShutdown.await(io);
    }

    public synchronized void onDisconnect() {
        if (io.isShutdown()) return;
        cancelSession();
        localPlayerUuid = null;
        pendingSinceMs = 0L;
        confirmedAt.clear();
        // Keep the handle so the next menu tick can unsubscribe from the old roster.
        if (watchId != null && !watched.isEmpty()) watchUncertain = true;
    }

    private void cancelSession() {
        session++;
        if (publicationTask != null) publicationTask.cancel(true);
        publicationTask = null;
        cancelQuery();
    }

    private void cancelQuery() {
        cacheEpoch++;
        if (queryTask != null) queryTask.cancel(true);
        queryTask = null;
    }

    private static boolean running(Future<?> task) {
        return task != null && !task.isDone();
    }

    public void tick(MinecraftClient client) {
        if (io.isShutdown()) return;
        if (client == null || client.player == null || client.world == null
                || client.getNetworkHandler() == null) {
            localPlayerUuid = null;
            if (System.currentTimeMillis() >= nextQueryAllowedMs && PhazeEventService.getInstance().isConnected()) {
                synchronized (this) {
                    if (needsWatchUpdate(Set.of())) query(List.of(), Set.of(), true);
                }
            }
            pendingSinceMs = 0L;
            return;
        }

        UUID currentUuid = client.player.getUuid();
        if (!currentUuid.equals(localPlayerUuid)) {
            localPlayerUuid = currentUuid;
            publishLocalState();
        }

        long now = System.currentTimeMillis();
        if (publicationDue(now)) {
            prepareLocalState(currentUuid);
        }
        if (now - lastRosterCheckMs < ROSTER_CHECK_MS) return;
        lastRosterCheckMs = now;

        List<UUID> loaded = loadedPlayerUuids(client);
        trimCache(loaded);
        if (running(queryTask)) return;
        reconcile(loaded, now, PhazeEventService.getInstance().isConnected());
    }

    synchronized boolean needsWatchUpdate(Set<UUID> roster) {
        return watchId != null && (watchUncertain || !watched.equals(roster));
    }

    private synchronized void reconcile(List<UUID> loaded, long now, boolean live) {
        Set<UUID> roster = !live || watchId == null ? Set.of()
                : watched.size() == loaded.size() && watched.containsAll(loaded) ? watched : Set.copyOf(loaded);
        List<UUID> unknown = unconfirmed(loaded, now, live);
        if (unknown.isEmpty() && (!live || !needsWatchUpdate(roster))) {
            pendingSinceMs = 0L;
            return;
        }
        if (pendingSinceMs == 0L) pendingSinceMs = now;
        if (now - pendingSinceMs < BATCH_WINDOW_MS || now < nextQueryAllowedMs) return;
        if (query(unknown, roster, live)) pendingSinceMs = 0L;
    }

    public synchronized void publishLocalState() {
        if (!io.isShutdown()) publishAfterMs = 0L;
    }

    boolean publicationDue(long now) {
        return !io.isShutdown() && !running(publicationTask) && now >= publishAfterMs && now >= nextPublishAllowedMs;
    }

    public synchronized void requestRefresh() {
        requestRefresh(null);
    }

    public synchronized void requestRefresh(String handle) {
        if (io.isShutdown()) return;
        watchId = handle;
        watchUncertain = false;
        watched = Set.of();
        sequence = 0;
        cancelQuery();
        confirmedAt.clear();
    }

    public synchronized void acceptEvent(JsonObject event) {
        if (io.isShutdown()) return;
        try {
            if (event.has("source") && !"phaze".equals(event.get("source").getAsString())) return;
            UUID uuid = UUID.fromString(event.get("playerUuid").getAsString());
            RemoteCosmetic decoded = decode(
                    event.get("cosmetic").getAsString(),
                    event.get("equipped").getAsBoolean(),
                    event.get("updatedAt").getAsLong()
            );
            putIfNewer(uuid, decoded);
            confirmedAt.put(uuid, System.currentTimeMillis());
            cacheChanged = true;
        } catch (Exception error) {
            LOG.debug("invalid cosmetic event: {}", error.toString());
        }
    }

    public String selectionFor(UUID playerUuid) {
        return wingSelectionFor(playerUuid);
    }

    public String selectionFor(UUID playerUuid, CosmeticsState.CosmeticType type) {
        RemoteCosmetic state = playerUuid == null ? null : states.get(playerUuid);
        return state == null ? null : state.selections.get(type);
    }

    public String wingSelectionFor(UUID playerUuid) {
        return selectionFor(playerUuid, CosmeticsState.CosmeticType.WING);
    }

    public String hatSelectionFor(UUID playerUuid) {
        return selectionFor(playerUuid, CosmeticsState.CosmeticType.HAT);
    }

    public String petSelectionFor(UUID playerUuid) {
        return selectionFor(playerUuid, CosmeticsState.CosmeticType.PET);
    }

    private record Publication(String apiBase, String clientId, String cosmetic, boolean equipped) {}

    private void prepareLocalState(UUID playerUuid) {
        RemoteRulesService rules = RemoteRulesService.getInstance();
        String apiBase = rules.getApiBase();
        if (apiBase == null || apiBase.isBlank()) {
            nextPublishAllowedMs = System.currentTimeMillis() + FAILURE_BACKOFF_MIN_MS;
            return;
        }

        publishAfterMs = Long.MAX_VALUE;
        CosmeticsState local = CosmeticsState.getInstance();
        String cosmetic;
        synchronized (local) {
            cosmetic = CosmeticIds.encode(local::equippedSelection);
        }
        boolean equipped = !cosmetic.equals(CosmeticIds.EMPTY);
        Publication payload = new Publication(apiBase, rules.getClientId(), cosmetic, equipped);
        synchronized (this) {
            if (io.isShutdown()) return;
            if (payload.equals(publishedPayloads.get(playerUuid))) return;
            publishedPayloads.remove(playerUuid);
            nextPublishAllowedMs = System.currentTimeMillis() + 125L;
            long expected = session;
            publicationTask = io.submit(() -> sendLocalState(expected, playerUuid, payload));
        }
    }

    private void sendLocalState(long expected, UUID playerUuid, Publication payload) {
        try {
            if (io.isShutdown()) return;
            JsonObject body = new JsonObject();
            body.addProperty("clientId", payload.clientId);
            body.addProperty("playerUuid", playerUuid.toString());
            body.addProperty("source", "phaze");
            body.addProperty("cosmetic", payload.cosmetic);
            body.addProperty("equipped", payload.equipped);
            request(payload.apiBase, "/api/cosmetics/state", body);
            synchronized (this) {
                if (io.isShutdown() || expected != session) return;
                publishRetryMs = 500L;
                publishedPayloads.putLast(playerUuid, payload);
                if (publishedPayloads.size() > 64) publishedPayloads.pollFirstEntry();
            }
        } catch (HttpStatusException error) {
            LOG.debug("state publish rejected: HTTP {}", error.status);
            if (error.status == 408 || error.status == 429 || error.status >= 500) retryPublish(expected, error.status);
        } catch (Exception error) {
            LOG.debug("state publish failed: {}", error.toString());
            retryPublish(expected, 0);
        }
    }

    private synchronized void retryPublish(long expected, int status) {
        if (io.isShutdown() || session != expected) return;
        long delay = status == 429 ? RATE_LIMITED_BACKOFF_MS : publishRetryMs;
        if (status != 429) publishRetryMs = Math.min(FAILURE_BACKOFF_MIN_MS, publishRetryMs * 2);
        nextPublishAllowedMs = System.currentTimeMillis() + delay;
        publishLocalState();
    }

    private synchronized boolean query(List<UUID> playerUuids, Set<UUID> roster, boolean live) {
        if (io.isShutdown() || running(queryTask)) return false;
        String apiBase = RemoteRulesService.getInstance().getApiBase();
        if (apiBase == null || apiBase.isBlank()) return false;
        List<UUID> requested = List.copyOf(playerUuids.size() > MAX_QUERY_PLAYERS
                ? playerUuids.subList(0, MAX_QUERY_PLAYERS)
                : playerUuids);
        long startedAt = System.currentTimeMillis();
        int epoch = cacheEpoch;
        String handle = live && needsWatchUpdate(roster) ? watchId : null;
        if (handle != null) {
            for (UUID uuid : roster) if (!watched.contains(uuid)) confirmedAt.remove(uuid);
            watchUncertain = true;
        }
        long serial = ++sequence;
        nextQueryAllowedMs = startedAt + MIN_QUERY_INTERVAL_MS;
        queryTask = io.submit(() -> {
            try {
                JsonObject body = queryBody(requested, handle, serial, roster);
                JsonObject response = request(apiBase, "/api/cosmetics/query", body);
                JsonArray array = response.getAsJsonArray("states");
                if (array == null) throw new IllegalStateException("Missing cosmetic snapshot");
                Map<UUID, RemoteCosmetic> returned = new HashMap<>();
                if (array != null) {
                    for (JsonElement element : array) {
                        if (!element.isJsonObject()) continue;
                        JsonObject value = element.getAsJsonObject();
                        String source = value.has("source") ? value.get("source").getAsString() : "phaze";
                        if (!"phaze".equals(source)) continue;
                        UUID uuid = UUID.fromString(value.get("playerUuid").getAsString());
                        returned.merge(uuid, decode(
                                value.get("cosmetic").getAsString(),
                                value.get("equipped").getAsBoolean(),
                                value.get("updatedAt").getAsLong()
                        ), (a, b) -> a.updatedAt > b.updatedAt ? a : b);
                    }
                }
                synchronized (this) {
                    if (epoch != cacheEpoch) return;
                    if (handle != null) {
                        if (response.has("watching") && response.get("watching").getAsBoolean()) {
                            watched = roster;
                            watchUncertain = false;
                        } else {
                            queryTask = null; // The current request is complete.
                            requestRefresh();
                            return;
                        }
                    }
                    applyRoster(epoch, startedAt, requested, returned);
                }
            } catch (HttpStatusException error) {
                LOG.debug("roster query rejected: HTTP {}", error.status);
                queryFailed(epoch, requested, error.status);
            } catch (Exception error) {
                LOG.debug("roster query failed: {}", error.toString());
                queryFailed(epoch, requested, 0);
            }
        });
        return true;
    }

    static JsonObject queryBody(List<UUID> requested, String handle, long serial, Set<UUID> roster) {
        JsonObject body = new JsonObject();
        JsonArray ids = new JsonArray();
        requested.forEach(uuid -> ids.add(uuid.toString()));
        body.add("playerUuids", ids);
        JsonArray sources = new JsonArray();
        sources.add("phaze");
        body.add("sources", sources);
        if (handle != null) {
            JsonObject watch = new JsonObject();
            watch.addProperty("id", handle);
            watch.addProperty("sequence", serial);
            if (roster.size() > 512) watch.add("players", com.google.gson.JsonNull.INSTANCE);
            else if (roster.size() != requested.size() || !roster.containsAll(requested)) {
                JsonArray players = new JsonArray();
                roster.forEach(uuid -> players.add(uuid.toString()));
                watch.add("players", players);
            }
            body.add("watch", watch);
        }
        return body;
    }

    private synchronized void applyRoster(int epoch, long startedAt, List<UUID> requested,
                                          Map<UUID, RemoteCosmetic> returned) {
        if (io.isShutdown() || cacheEpoch != epoch) return;
        cacheChanged = true;
        long confirmed = System.currentTimeMillis();
        for (UUID uuid : requested) {
            RemoteCosmetic next = returned.get(uuid);
            if (next != null) putIfNewer(uuid, next);
            else states.computeIfPresent(uuid, (ignored, current) ->
                    current.receivedAt < startedAt ? null : current);
            confirmedAt.put(uuid, confirmed);
        }
        failureBackoffMs = FAILURE_BACKOFF_MIN_MS;
    }

    private synchronized void queryFailed(int epoch, List<UUID> requested, int status) {
        if (io.isShutdown() || cacheEpoch != epoch) return;
        if (watchUncertain) {
            watched = Set.of();
            confirmedAt.clear();
        }
        if (status == 429) {
            nextQueryAllowedMs = System.currentTimeMillis() + RATE_LIMITED_BACKOFF_MS;
            return;
        }
        long delay = failureBackoffMs;
        failureBackoffMs = Math.min(FAILURE_BACKOFF_MAX_MS, delay * 2L);
        nextQueryAllowedMs = System.currentTimeMillis() + delay;
    }

    private JsonObject request(String base, String path, JsonObject body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)
                URI.create(base + path).toURL().openConnection();
        boolean consumed = false;
        try {
            boolean publishing = path.equals("/api/cosmetics/state");
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(publishing ? 3_000 : CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(publishing ? 3_000 : READ_TIMEOUT_MS);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                            + "AppleWebKit/537.36 (KHTML, like Gecko) "
                            + "Chrome/126.0.0.0 Safari/537.36");
            connection.setDoOutput(true);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new HttpStatusException(status);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder json = new StringBuilder();
                char[] buffer = new char[2048];
                int count;
                while ((count = reader.read(buffer)) >= 0) {
                    json.append(buffer, 0, count);
                }
                consumed = true;
                if (json.isEmpty()) return new JsonObject();
                JsonElement parsed = JsonParser.parseString(json.toString());
                return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
            }
        } finally {
            if (!consumed) connection.disconnect();
        }
    }

    private List<UUID> loadedPlayerUuids(MinecraftClient client) {
        List<UUID> result = new ArrayList<>();
        for (AbstractClientPlayerEntity player : client.world.getPlayers()) {
            if (player == client.player) continue;
            UUID uuid = player.getUuid();
            if (uuid.version() == 2) continue;
            result.add(uuid);
        }
        return result;
    }

    List<UUID> unconfirmed(List<UUID> loaded, long now, boolean live) {
        long ttl = !live ? OFFLINE_STALE_MS : watchId == null ? LIVE_STALE_MS : watchRefreshMs;
        List<UUID> result = new ArrayList<>();
        for (UUID uuid : loaded) {
            Long confirmed = confirmedAt.get(uuid);
            if (confirmed == null || now - confirmed >= ttl || (live && watchId != null && !watched.contains(uuid))) {
                result.add(uuid);
            }
        }
        if (result.size() > MAX_QUERY_PLAYERS) result.sort(Comparator.comparingLong(id -> confirmedAt.getOrDefault(id, 0L)));
        return result;
    }

    private synchronized void trimCache(List<UUID> loaded) {
        if (!cacheChanged) return;
        cacheChanged = false;
        if (confirmedAt.size() + states.size() <= MAX_CACHED_PLAYERS) return;
        Set<UUID> cached = new HashSet<>(confirmedAt.keySet());
        cached.addAll(states.keySet());
        if (cached.size() <= MAX_CACHED_PLAYERS) return;
        Set<UUID> keep = new HashSet<>(loaded);
        cached.stream().sorted(Comparator.comparing((UUID uuid) -> keep.contains(uuid))
                .thenComparingLong(uuid -> confirmedAt.getOrDefault(uuid, 0L)))
                .limit(cached.size() - MAX_CACHED_PLAYERS).forEach(uuid -> {
                    confirmedAt.remove(uuid);
                    states.remove(uuid);
                });
    }

    private void putIfNewer(UUID uuid, RemoteCosmetic next) {
        states.compute(uuid, (ignored, current) ->
                current == null || next.updatedAt >= current.updatedAt ? next : current);
    }

    private static RemoteCosmetic decode(String value, boolean equipped, long updatedAt) {
        return new RemoteCosmetic(CosmeticIds.decode(value, equipped), updatedAt, System.currentTimeMillis());
    }

    private record RemoteCosmetic(Map<CosmeticsState.CosmeticType, String> selections, long updatedAt, long receivedAt) {}

    private static final class HttpStatusException extends Exception {
        final int status;

        HttpStatusException(int status) {
            super("HTTP " + status, null, false, false);
            this.status = status;
        }
    }
}
