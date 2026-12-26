package vorga.phazeclient.base.util;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.client.MinecraftClient;
import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPOutputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
public final class RemoteRulesService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeRules");
    private static final Set<String> OFFLINE_FALLBACK_HIDDEN_MODULES = Set.of(
            "auc_helper",
            "auto_respawn",
            "auto_eat",
            "autonear",
            "autopotion",
            "autoreissue",
            "autoswap",
            "binds",
            "elytrautility",
            "fast_swap",
            "shifttap"
    );
    private static final String DEFAULT_API_BASE = "https://phazeclient.ru";
    private static final long HEARTBEAT_SECONDS = 600L;
    private static final long REFRESH_INTERVAL_SECONDS = 600L;
    private static final long LOCKDOWN_AFTER_MS = 20L * 60L * 1000L;
    private static final long STARTUP_GRACE_MS = 45_000L;
    private static final long RETRY_MIN_MS = 3_000L;
    private static final long RETRY_MAX_MS = 60_000L;
    private static final long MANIFEST_RETRY_MIN_MS = 15_000L;
    private static final long MANIFEST_RETRY_MAX_MS = 15L * 60L * 1_000L;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    static {
        System.setProperty("java.net.preferIPv4Stack", "true");
        System.setProperty("java.net.preferIPv6Addresses", "false");
    }
    private static final class Holder {
        static final RemoteRulesService INSTANCE = new RemoteRulesService();
    }
    public static RemoteRulesService getInstance() {
        return Holder.INSTANCE;
    }
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "phaze-rules-poll");
                t.setDaemon(true);
                return t;
            });
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean refreshInFlight = new AtomicBoolean(false);
    private final AtomicBoolean retryScheduled = new AtomicBoolean(false);
    private volatile long retryDelayMs = RETRY_MIN_MS;
    private final AtomicBoolean manifestUploaded = new AtomicBoolean(false);
    private final AtomicBoolean manifestRetryScheduled = new AtomicBoolean(false);
    private volatile long manifestRetryAtMs;
    private volatile long manifestRetryDelayMs = MANIFEST_RETRY_MIN_MS;
    private final String apiBase;
    private final boolean enabled;
    private final String clientId;
    private volatile Set<String> blocked = Collections.emptySet();
    private volatile Set<String> allowed = Collections.emptySet();
    private volatile String lastHost = null;
    private volatile String rulesHost = null;
    private volatile long lastRefreshMs = 0L;
    private volatile long lastSuccessfulFetchMs = 0L;
    private final long serviceStartMs = System.currentTimeMillis();
    private volatile int onlineCount = -1;
    private RemoteRulesService() {
        String configured = System.getProperty("phaze.rules.api", DEFAULT_API_BASE);
        while (configured.endsWith("/")) {
            configured = configured.substring(0, configured.length() - 1);
        }
        this.apiBase = configured;
        this.enabled = !configured.isEmpty();
        this.clientId = loadOrCreateClientId();
    }
    public int getOnlineCount() {
        return onlineCount;
    }
    public boolean isKnownClientUser(String username) {
        return PhazePlayerPresence.getInstance().isKnownUser(username);
    }
    public String getClientId() {
        return clientId;
    }
    public String getApiBase() {
        return apiBase;
    }
    public boolean isModuleExplicitlyAllowed(String moduleId) {
        if (moduleId == null || moduleId.isEmpty()) {
            return false;
        }
        if (isRulesApiUnavailableNow()) {
            return false;
        }
        String currentHost = ServerUtil.getCurrentServerHost();
        if (rulesHost == null || !rulesHost.equals(currentHost)) {
            return false;
        }
        return allowed.contains(moduleId.toLowerCase());
    }
    private String getCurrentUsername() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client == null || client.getSession() == null) return null;
            String username = client.getSession().getUsername();
            return username == null || username.isBlank() ? null : username;
        } catch (RuntimeException failure) {
            LOG.debug("Session unavailable during rules refresh ({})", failure.getClass().getSimpleName());
            return null;
        }
    }
    private String loadOrCreateClientId() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            Path runDir = client != null
                    ? client.runDirectory.toPath()
                    : Path.of(".");
            Path file = runDir.resolve("Phaze").resolve("files").resolve("client_id");
            if (Files.exists(file)) {
                String existing = Files.readString(file, StandardCharsets.UTF_8).trim();
                try {
                    UUID parsed = UUID.fromString(existing);
                    return parsed.toString();
                } catch (IllegalArgumentException badShape) {
                    LOG.debug("Stored client identifier is malformed, generating a replacement");
                }
            }
            String fresh = UUID.randomUUID().toString();
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, fresh, StandardCharsets.UTF_8);
            } catch (IOException writeFailed) {
                LOG.warn("Could not persist client identifier ({})", writeFailed.getClass().getSimpleName());
            }
            return fresh;
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Using temporary client identifier ({})", failure.getClass().getSimpleName());
            return UUID.randomUUID().toString();
        }
    }
    public synchronized void stop() {
        if (started.getAndSet(false)) PhazeEventService.getInstance().stop();
        scheduler.shutdownNow();
    }
    public synchronized void start() {
        if (!enabled || scheduler.isShutdown()) {
            return;
        }
        if (!started.compareAndSet(false, true)) {
            return;
        }
        scheduler.scheduleWithFixedDelay(
                this::heartbeat,
                  0L,
                  HEARTBEAT_SECONDS,
                TimeUnit.SECONDS
        );
        PhazeEventService.getInstance().start();
    }
    public boolean isModuleBlocked(String moduleId) {
        if (moduleId == null || moduleId.isEmpty()) {
            return false;
        }
        String normalized = moduleId.toLowerCase();
        String currentHost = ServerUtil.getCurrentServerHost();
        if (rulesHost == null || !rulesHost.equals(currentHost)) {
            if (ServerUtil.hasMirroredModuleRule(normalized)) {
                return !ServerUtil.isModuleAllowedByMirroredRules(normalized);
            }
            return false;
        }
        if (shouldUseOfflineModuleFallback()) {
            if (ServerUtil.hasMirroredModuleRule(normalized)) {
                return !ServerUtil.isModuleAllowedByMirroredRules(normalized);
            }
            return OFFLINE_FALLBACK_HIDDEN_MODULES.contains(normalized);
        }
        if (!enabled) {
            return false;
        }
        return blocked.contains(moduleId.toLowerCase());
    }
    public boolean shouldUseOfflineModuleFallback() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.isInSingleplayer()) {
            return false;
        }
        return isRulesApiUnavailableNow();
    }
    public boolean shouldHideModuleWhenOffline(String moduleId) {
        if (moduleId == null || moduleId.isEmpty()) {
            return false;
        }
        if (!shouldUseOfflineModuleFallback()) {
            return false;
        }
        String normalized = moduleId.toLowerCase();
        if (ServerUtil.hasMirroredModuleRule(normalized)) {
            return false;
        }
        return OFFLINE_FALLBACK_HIDDEN_MODULES.contains(normalized);
    }
    private boolean isStrictLockdownNow() {
        String host = ServerUtil.getCurrentServerHost();
        if (host == null || host.isEmpty()) return false;
        return isRulesApiUnavailableNow();
    }
    private boolean isRulesApiUnavailableNow() {
        if (!enabled) {
            return true;
        }
        long now = System.currentTimeMillis();
        if (now - serviceStartMs < STARTUP_GRACE_MS) return false;
        if (lastSuccessfulFetchMs <= 0L) return true;
        return (now - lastSuccessfulFetchMs) > LOCKDOWN_AFTER_MS;
    }
    public Set<String> getBlockedModuleIds() {
        return blocked;
    }
    public synchronized void requestRefresh() {
        if (!enabled || !started.get()) {
            return;
        }
        String host = ServerUtil.getCurrentServerHost();
        if (host == null) {
            host = "";
        }
        lastHost = host;
        lastRefreshMs = 0L;
        String requestedHost = host;
        scheduler.execute(() -> fetchAsync(requestedHost, true));
    }
    private static Set<String> readModuleIds(JsonObject obj, String field) {
        Set<String> out = new HashSet<>();
        if (obj.has(field) && obj.get(field).isJsonArray()) {
            JsonArray arr = obj.getAsJsonArray(field);
            for (JsonElement el : arr) {
                if (el.isJsonPrimitive()) {
                    out.add(el.getAsString().toLowerCase());
                }
            }
        }
        return out;
    }
    private void heartbeat() {
        try {
            String host = ServerUtil.getCurrentServerHost();
            if (host == null) host = "";
            boolean hostChanged = !host.equals(lastHost);
            long now = System.currentTimeMillis();
            boolean stale = (now - lastRefreshMs) >= REFRESH_INTERVAL_SECONDS * 1000L;
            if (hostChanged) {
                lastHost = host;
                fetchAsync(host, true);
            } else if (stale) {
                fetchAsync(host, false);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Rules heartbeat failed ({})", failure.getClass().getSimpleName());
        }
    }
    private synchronized void fetchAsync(String host, boolean bypassCache) {
        if (!started.get() || !refreshInFlight.compareAndSet(false, true)) {
            return;
        }
        scheduler.execute(() -> {
            try {
                fetch(host, bypassCache);
            } catch (IOException | InterruptedException | RuntimeException failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                if (!started.get()) return;
                LOG.warn("Rules refresh failed ({})", failure.getClass().getSimpleName());
                lastRefreshMs = 0L;
                scheduleRetry();
            } finally {
                refreshInFlight.set(false);
            }
        });
    }
    private void scheduleRetry() {
        if (!retryScheduled.compareAndSet(false, true)) {
            return;
        }
        long delay = retryDelayMs;
        retryDelayMs = Math.min(RETRY_MAX_MS, delay * 2L);
        try {
            scheduler.schedule(() -> {
                retryScheduled.set(false);
                heartbeat();
            }, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException shutDown) {
            retryScheduled.set(false);
        }
    }
    private void fetch(String host, boolean bypassCache) throws IOException, InterruptedException {
        String encodedHost = URLEncoder.encode(host == null ? "" : host, StandardCharsets.UTF_8);
        String encodedClient = URLEncoder.encode(clientId, StandardCharsets.UTF_8);
        String username = getCurrentUsername();
        String encodedUsername = URLEncoder.encode(username == null ? "" : username, StandardCharsets.UTF_8);
        String encodedFresh = bypassCache ? "&fresh=1" : "";
        URI uri = URI.create(
                apiBase
                        + "/api/module-rules?host="
                        + encodedHost
                        + "&clientId="
                        + encodedClient
                        + "&username="
                        + encodedUsername
                        + encodedFresh);
        var request = PhazeHttpTransport.request(uri, "GET", null, READ_TIMEOUT_MS)
                .setHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                        + "AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/126.0.0.0 Safari/537.36");
        if (bypassCache) {
            request.header("Cache-Control", "no-cache, no-store, max-age=0")
                    .header("Pragma", "no-cache");
        }
        HttpResponse<byte[]> response = PhazeHttpTransport.sendRetrying(request.build());
        int status = response.statusCode();
        if (status != 200) throw new IOException("HTTP " + status);
        String body = PhazeHttpTransport.body(response);
        retryDelayMs = RETRY_MIN_MS;
        JsonElement parsed = JsonParser.parseString(body);
        if (!parsed.isJsonObject()) return;
        JsonObject obj = parsed.getAsJsonObject();
        Set<String> next = readModuleIds(obj, "blocked");
        Set<String> nextAllowed = readModuleIds(obj, "allowed");
        if (obj.has("online") && obj.get("online").isJsonPrimitive()) {
            try {
                onlineCount = obj.get("online").getAsInt();
            } catch (NumberFormatException malformed) {
                LOG.debug("Invalid online count, keeping the previous value");
            }
        }
        PhazeAnnouncements.acceptAll(obj.get("announcements"));
        PhazePlayerPresence.getInstance().refreshFromRulesPayload(
                obj,
                apiBase,
                CONNECT_TIMEOUT_MS,
                READ_TIMEOUT_MS
        );
        if (host == null ? lastHost == null : host.equals(lastHost)) {
            blocked = Collections.unmodifiableSet(next);
            allowed = Collections.unmodifiableSet(nextAllowed);
            rulesHost = host;
            lastRefreshMs = System.currentTimeMillis();
            lastSuccessfulFetchMs = lastRefreshMs;
        }
        if (started.get()) uploadManifestIfDue();
    }

    private void uploadManifestIfDue() {
        if (System.currentTimeMillis() < manifestRetryAtMs || !manifestUploaded.compareAndSet(false, true)) return;
        try {
            pushManifest();
            manifestRetryAtMs = 0L;
            manifestRetryDelayMs = MANIFEST_RETRY_MIN_MS;
        } catch (ManifestRejectedException rejected) {
            LOG.warn("manifest upload rejected: {}", rejected.getMessage());
        } catch (IOException | InterruptedException | RuntimeException failure) {
            manifestUploaded.set(false);
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            if (!started.get()) return;
            LOG.warn("Manifest upload failed ({})", failure.getClass().getSimpleName());
            scheduleManifestRetry();
        }
    }

    private void scheduleManifestRetry() {
        long delay = manifestRetryDelayMs;
        manifestRetryDelayMs = Math.min(MANIFEST_RETRY_MAX_MS, delay * 2L);
        manifestRetryAtMs = System.currentTimeMillis() + delay;
        if (!manifestRetryScheduled.compareAndSet(false, true)) return;
        try {
            scheduler.schedule(() -> {
                manifestRetryScheduled.set(false);
                if (!started.get() || scheduler.isShutdown()) return;
                uploadManifestIfDue();
            }, delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            manifestRetryScheduled.set(false);
        }
    }

    private void pushManifest() throws IOException, InterruptedException {
        byte[] manifestBytes;
        String signature;
        try (InputStream manifest = RemoteRulesService.class.getResourceAsStream(
                "/phaze/module-manifest.json");
             InputStream signatureStream = RemoteRulesService.class.getResourceAsStream(
                     "/phaze/module-manifest.sig")) {
            if (manifest == null || signatureStream == null) {
                throw new IOException("signed module manifest is missing from JAR");
            }
            manifestBytes = manifest.readAllBytes();
            signature = new String(signatureStream.readAllBytes(), StandardCharsets.US_ASCII).trim();
        }
        if (manifestBytes.length == 0 || signature.isEmpty()) {
            throw new IOException("signed module manifest is empty");
        }
        JsonObject body = new JsonObject();
        body.addProperty("clientId", clientId);
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(manifestBytes);
        }
        body.addProperty("payload", Base64.getEncoder().encodeToString(compressed.toByteArray()));
        body.addProperty("payloadEncoding", "gzip");
        body.addProperty("signature", signature);
        int status = sendManifest(body);
        if (status == 400 || status == 415 || status == 403) {
            body.remove("payloadEncoding");
            body.addProperty("payload", Base64.getEncoder().encodeToString(manifestBytes));
            status = sendManifest(body);
        }
        if (status >= 400 && status < 500 && status != 408 && status != 429) {
            throw new ManifestRejectedException("manifest POST returned " + status);
        }
        if (status != 204 && status != 200) {
            throw new IOException("manifest POST returned " + status);
        }
    }

    private int sendManifest(JsonObject body) throws IOException, InterruptedException {
        URI uri = URI.create(apiBase + "/api/manifest");
        var request = PhazeHttpTransport.request(uri, "POST", body.toString(), READ_TIMEOUT_MS)
                .setHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                        + "AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/126.0.0.0 Safari/537.36")
                .build();
        HttpResponse<byte[]> response = PhazeHttpTransport.sendRetrying(request);
        return response.statusCode();
    }
    private static final class ManifestRejectedException extends IOException {
        ManifestRejectedException(String message) {
            super(message);
        }
    }
}
