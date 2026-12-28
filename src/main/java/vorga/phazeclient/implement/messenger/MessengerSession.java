package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.base.util.ChatIdentity;
import vorga.phazeclient.base.util.MessengerService.ChatUser;
import vorga.phazeclient.base.util.RemoteRulesService;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static vorga.phazeclient.base.util.MessengerService.MESSAGE_BLOCKED;

/** Owns authentication for the HTTP worker and event stream. No network work on UI accessors. */
public final class MessengerSession implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int SESSION_TIMEOUT_MS = 10_000;
    private static final int SESSION_ATTEMPTS = 3;

    public record HttpResult(int status, String body) {}

    public interface Transport {
        HttpResult send(String method, String path, String body, String token, int timeoutMs, HttpClient.Version freshProtocol);
        HttpResponse<InputStream> openStream(String token) throws IOException, InterruptedException;
    }

    private final Transport transport;
    private final Consumer<String> status;
    private final Consumer<ChatUser> onLogin;
    // Token text can be reused. Each successful login publishes a distinct identity.
    static final class Login {
        private final String token;

        private Login(String token) {
            this.token = token;
        }
    }

    private final AtomicReference<Login> login = new AtomicReference<>();
    private volatile boolean closed;

    Login generation() {
        return login.get();
    }

    boolean current(Login expected) {
        return expected != null && !closed && login.get() == expected;
    }

    public MessengerSession(Transport transport, Consumer<String> status, Consumer<ChatUser> onLogin) {
        this.transport = transport;
        this.status = status;
        this.onLogin = onLogin;
    }

    public boolean active() {
        return !closed && login.get() != null;
    }

    // ensure() holds the session monitor during network I/O. Shutdown must never wait for it.
    @Override
    public void close() {
        closed = true;
        login.set(null);
    }

    public HttpResult request(String method, String path, String body) {
        Login expected = generation();
        if (closed || expected == null) return new HttpResult(401, "{}");
        HttpResult result = transport.send(method, path, body, expected.token, READ_TIMEOUT_MS, null);
        if (closed) return new HttpResult(599, "{}");
        if (result.status() == 401) login.compareAndSet(expected, null);
        else if ("GET".equals(method) && !current(expected)) return new HttpResult(599, "{}");
        return result;
    }

    HttpResponse<InputStream> openStream(Login expected) throws IOException, InterruptedException {
        if (!current(expected)) throw new IOException("Session expired");
        HttpResponse<InputStream> response = transport.openStream(expected.token);
        if (response.statusCode() == 401) login.compareAndSet(expected, null);
        return response;
    }

    public synchronized boolean ensure() {
        if (closed) return false;
        if (active()) return true;
        try {
            String base = RemoteRulesService.getInstance().getApiBase();
            if (base == null || base.isBlank()) {
                status.accept("Messenger disabled");
                return false;
            }
            String clientId = RemoteRulesService.getInstance().getClientId();
            String username = chatUsername();
            ChatIdentity identity = ChatIdentity.get();
            String lastFailure = "Session unavailable";
            for (int attempt = 0; attempt < SESSION_ATTEMPTS; attempt++) {
                if (closed || Thread.currentThread().isInterrupted()) return false;
                HttpClient.Version protocol = attempt == 1
                        ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1;
                JsonObject body = new JsonObject();
                body.addProperty("clientId", clientId);
                body.addProperty("username", username);
                if (identity != null) {
                    HttpResult challenge = transport.send("POST", "/api/chat/challenge", "{}", null,
                            SESSION_TIMEOUT_MS, protocol);
                    if (closed) return false;
                    if (challenge.status() == 200) {
                        String value = JsonParser.parseString(challenge.body()).getAsJsonObject()
                                .get("challenge").getAsString();
                        ChatIdentity.Proof signed = identity.sign(value, clientId, username);
                        JsonObject proof = new JsonObject();
                        proof.addProperty("challenge", value);
                        proof.addProperty("deviceKey", signed.deviceKey());
                        proof.addProperty("deviceSignature", signed.deviceSignature());
                        proof.addProperty("machineKey", signed.machineKey());
                        proof.addProperty("machineSignature", signed.machineSignature());
                        body.add("proof", proof);
                    } else if (challenge.status() != 404) {
                        lastFailure = parseError(challenge.body(), "Session unavailable");
                        if (!isTransientSessionStatus(challenge.status()) || !retrySession(attempt)) {
                            status.accept(lastFailure);
                            return false;
                        }
                        continue;
                    }
                }
                if (closed) return false;
                HttpResult result = transport.send("POST", "/api/chat/session", body.toString(), null,
                        SESSION_TIMEOUT_MS, protocol);
                if (closed) return false;
                if (result.status() == 201) {
                    JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
                    String nextToken = root.get("token").getAsString();
                    if (nextToken.isBlank()) throw new IllegalStateException("Empty messenger token");
                    JsonObject user = root.getAsJsonObject("user");
                    onLogin.accept(new ChatUser(user.get("id").getAsString(), usernameOf(user)));
                    login.set(new Login(nextToken));
                    if (closed) {
                        login.set(null);
                        return false;
                    }
                    status.accept("Online");
                    return true;
                }
                lastFailure = parseError(result.body(), "Session unavailable");
                if (!isTransientSessionStatus(result.status())) {
                    status.accept(lastFailure);
                    return false;
                }
                if (!retrySession(attempt)) break;
            }
            status.accept(lastFailure);
            LOG.warn("Messenger session could not be established after {} attempts", SESSION_ATTEMPTS);
            return false;
        } catch (RuntimeException | GeneralSecurityException throwable) {
            status.accept("Network unavailable");
            LOG.debug("Messenger session failed", throwable);
            return false;
        }
    }

    private boolean retrySession(int attempt) {
        if (attempt + 1 >= SESSION_ATTEMPTS) return false;
        try {
            Thread.sleep(250L * (attempt + 1));
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isTransientSessionStatus(int status) {
        return status == 599 || status == 408 || status == 425 || status == 500
                || status == 502 || status == 503 || status == 504;
    }

    private static String currentUsername() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();
            return client == null || client.getSession() == null ? "Player" : client.getSession().getUsername();
        } catch (RuntimeException | LinkageError unavailable) {
            LOG.debug("Messenger username unavailable", unavailable);
            return "Player";
        }
    }

    private static String chatUsername() {
        String name = currentUsername();
        if (name == null) return null;
        String trimmed = name.trim();
        return trimmed.matches("[A-Za-z0-9_]{1,16}") ? trimmed : null;
    }

    private static String usernameOf(JsonObject object) {
        return object != null && object.has("username") && !object.get("username").isJsonNull()
                ? object.get("username").getAsString() : "Unknown";
    }

    public static String parseError(String body, String fallback) {
        try {
            JsonObject object = JsonParser.parseString(body).getAsJsonObject();
            if (object.has("reason")) return MESSAGE_BLOCKED + object.get("reason").getAsString();
            if (object.has("error")) {
                String error = object.get("error").getAsString();
                return "not_found".equals(error) ? "Chat server is outdated" : error;
            }
            return fallback;
        } catch (RuntimeException malformed) {
            return fallback;
        }
    }
}
