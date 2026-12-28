package vorga.phazeclient.implement.menu.components.implement.other;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import vorga.phazeclient.base.util.HardwareId;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.RemoteRulesService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class ConfigShareApi {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/126.0.0.0 Safari/537.36";

    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
    private static final Pattern CODE = Pattern.compile("[a-z0-9_]{1,5}-[a-z0-9]{4}-[a-z0-9]{4}");
    private static final ThreadPoolExecutor NETWORK = new ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().name("Phaze-ConfigShare-", 1).factory());
    static {
        NETWORK.allowCoreThreadTimeOut(true);
    }

    private ConfigShareApi() {}

    record Failure(String key, int argument) {
        String localized() {
            return Lang.t(key).replace("%d", Integer.toString(argument));
        }
    }

    record Result<T>(T value, Failure error) {
        Result {
            if ((value == null) == (error == null)) throw new IllegalArgumentException("Expected one result");
        }

        static <T> Result<T> failure(String key) {
            return new Result<>(null, new Failure(key, 0));
        }
    }

    record Download(String payload, String name) {}

    static boolean validCode(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    private static boolean validPayload(String value) {
        return value != null && value.startsWith("PHAZE1:") && value.length() > "PHAZE1:".length();
    }

    static CompletableFuture<Result<String>> upload(String share, String author, Integer maxUses, String name) {
        if (!validPayload(share)) return CompletableFuture.completedFuture(Result.failure("status.cloud_bad_payload"));
        if (maxUses != null && maxUses <= 0) {
            return CompletableFuture.completedFuture(Result.failure("status.invalid_max_uses"));
        }
        return submit(() -> {
            String base = apiBase();
            if (base == null) return Result.failure("status.cloud_disabled_detail");
            JsonObject body = new JsonObject();
            body.addProperty("payload", share);
            if (author != null && !author.isBlank()) body.addProperty("author", author.trim());
            if (name != null && !name.isBlank()) body.addProperty("name", name.trim());
            if (maxUses != null) body.addProperty("maxUses", maxUses);
            body.addProperty("clientId", RemoteRulesService.getInstance().getClientId());
            String hwid = HardwareId.get();
            if (hwid != null) body.addProperty("hwid", hwid);
            try {
                Response response = send(base + "/api/configs", "POST", body.toString());
                return parseUpload(response.status, response.body);
            } catch (IOException e) {
                // The server may already have committed a POST before the connection was lost.
                return Result.failure("status.cloud_upload_unconfirmed");
            }
        });
    }

    static CompletableFuture<Result<Download>> download(String code) {
        String id = code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
        if (!validCode(id)) return CompletableFuture.completedFuture(Result.failure("status.cloud_bad_code"));
        return submit(() -> {
            String base = apiBase();
            if (base == null) return Result.failure("status.cloud_disabled_detail");
            try {
                Response response = send(base + "/api/configs/" + URLEncoder.encode(id, StandardCharsets.UTF_8), "GET", null);
                return parseDownload(response.status, response.body);
            } catch (IOException e) {
                return Result.failure("status.cloud_network_error");
            }
        });
    }

    static Result<String> parseUpload(int status, String raw) {
        if (status == 201) {
            String id = stringField(parseObject(raw), "id");
            return validCode(id) ? new Result<>(id, null) : Result.failure("status.cloud_bad_response");
        }
        if (status == 429) {
            JsonObject json = parseObject(raw);
            if ("quota_exceeded".equals(stringField(json, "error"))) {
                JsonElement value = json.get("limit");
                int limit = 5;
                if (value != null) {
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                        return Result.failure("status.cloud_bad_response");
                    }
                    try {
                        limit = Integer.parseInt(value.getAsString());
                    } catch (NumberFormatException invalid) {
                        return Result.failure("status.cloud_bad_response");
                    }
                    if (limit < 0) return Result.failure("status.cloud_bad_response");
                }
                return new Result<>(null, new Failure("status.cloud_quota_exceeded", limit));
            }
            return Result.failure("status.cloud_rate_limited");
        }
        if (status == 400) return Result.failure("status.cloud_bad_payload");
        return new Result<>(null, new Failure("status.cloud_server_error", status));
    }

    static Result<Download> parseDownload(int status, String raw) {
        if (status == 200) {
            JsonObject json = parseObject(raw);
            String payload = stringField(json, "payload");
            String name = stringField(json, "name");
            if (!validPayload(payload) || (name == null && json.has("name") && !json.get("name").isJsonNull())) {
                return Result.failure("status.cloud_bad_response");
            }
            return new Result<>(new Download(payload, name), null);
        }
        return switch (status) {
            case 400 -> Result.failure("status.cloud_bad_code");
            case 404 -> Result.failure("status.cloud_not_found");
            case 410 -> Result.failure("status.cloud_exhausted");
            case 429 -> Result.failure("status.cloud_rate_limited");
            default -> new Result<>(null, new Failure("status.cloud_server_error", status));
        };
    }

    private static String stringField(JsonObject object, String key) {
        JsonElement field = object == null ? null : object.get(key);
        return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                ? field.getAsString() : null;
    }

    private static JsonObject parseObject(String raw) {
        try {
            JsonElement parsed = JSON.fromJson(raw, JsonElement.class);
            return parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (JsonParseException invalid) {
            return null;
        }
    }

    static <T> CompletableFuture<Result<T>> submit(Supplier<Result<T>> operation) {
        return submit(operation, 50_000L);
    }

    // The queue timer and worker race to claim the same slot. Once the operation starts, only
    // the transport's own timeouts apply. Queue wait must never hide a successful POST response.
    static <T> CompletableFuture<Result<T>> submit(Supplier<Result<T>> operation, long queueTimeoutMs) {
        CompletableFuture<Result<T>> result = new CompletableFuture<>();
        CompletableFuture<Boolean> started = new CompletableFuture<>();
        Request<T> request = new Request<>(operation, result, started);
        try {
            NETWORK.execute(request);
            started.completeOnTimeout(false, queueTimeoutMs, TimeUnit.MILLISECONDS).thenAccept(running -> {
                if (!running) {
                    NETWORK.remove(request);
                    result.complete(Result.failure("status.cloud_rate_limited"));
                }
            });
        } catch (RejectedExecutionException busy) {
            result.complete(Result.failure("status.cloud_rate_limited"));
        }
        return result;
    }

    private record Request<T>(Supplier<Result<T>> operation, CompletableFuture<Result<T>> result,
                              CompletableFuture<Boolean> started) implements Runnable {
        @Override public void run() {
            if (!started.complete(true) || result.isDone()) return;
            try {
                result.complete(operation.get());
            } catch (RuntimeException failure) {
                result.completeExceptionally(failure);
            }
        }
    }

    public static void shutdown() {
        for (Runnable task : NETWORK.shutdownNow()) {
            if (task instanceof Request<?> request) {
                request.result().cancel(false);
                request.started().complete(false);
            }
        }
    }

    private static String apiBase() {
        String base = RemoteRulesService.getInstance().getApiBase();
        return base == null || base.isEmpty() ? null : base;
    }

    private record Response(int status, String body) {}

    private static Response send(String url, String method, String jsonBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setInstanceFollowRedirects(true);

            if (jsonBody != null) {
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                }
            }

            int status = conn.getResponseCode();

            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            return new Response(status, stream == null ? "" : readBody(stream));
        } finally {
            conn.disconnect();
        }
    }

    static String readBody(InputStream stream) throws IOException {
        try (stream) {
            byte[] bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) throw new IOException("Config response exceeds limit");
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
