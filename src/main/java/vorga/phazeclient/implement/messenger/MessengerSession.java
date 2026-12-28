package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.model.ChatUser;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.MessengerPayloads.usernameOf;

/** Owns authentication for the HTTP worker and event stream. No network work on UI accessors. */
public final class MessengerSession implements AutoCloseable {
    public static final String MESSAGE_BLOCKED = "Message blocked: ";
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final int READ_TIMEOUT_MS = 15_000;
    private static final int SESSION_TIMEOUT_MS = 10_000;
    private static final int SESSION_ATTEMPTS = 3;

    public record HttpResult(int status, String body) {}

    @FunctionalInterface
    public interface Signer {
        JsonObject sign(String challenge) throws GeneralSecurityException;
    }

    public record Account(String clientId, String username, Signer signer) {}

    public interface Transport {
        HttpResult send(String method, String path, String body, String token, int timeoutMs, HttpClient.Version freshProtocol);
        HttpResponse<InputStream> openStream(String token) throws IOException, InterruptedException;
    }

    private final Transport transport;
    private final Supplier<Account> accountProvider;
    private final Consumer<String> status;
    private final Consumer<ChatUser> onLogin;
    // Token text can be reused. Each successful login publishes a distinct identity.
    static final class Login {
        private final String token;

        private Login(String token) {
            this.token = token;
        }
    }

    // Separate from ensure()'s monitor: a login may block on the network. Only short local
    // mutations take this lock, before store locks. Never do I/O or invoke a UI listener here.
    private final Object publication = new Object();
    private volatile Login login;
    private volatile boolean closed;

    Login generation() {
        return login;
    }

    boolean current(Login expected) {
        return expected != null && !closed && login == expected;
    }

    // Recheck at the point of publication, after decoding a response or an SSE frame.
    boolean publish(Login expected, Runnable mutation) {
        synchronized (publication) {
            if (!current(expected)) return false;
            mutation.run();
            return true;
        }
    }

    public MessengerSession(Transport transport, Supplier<Account> accountProvider,
                            Consumer<String> status, Consumer<ChatUser> onLogin) {
        this.accountProvider = accountProvider;
        this.transport = transport;
        this.status = status;
        this.onLogin = onLogin;
    }

    public boolean active() {
        return !closed && login != null;
    }

    // ensure() holds the session monitor during network I/O. Shutdown must never wait for it.
    @Override
    public void close() {
        synchronized (publication) {
            closed = true;
            login = null;
        }
    }

    private boolean expire(Login expected, boolean report) {
        synchronized (publication) {
            if (!current(expected)) return false;
            login = null;
            if (report) status.accept("Session expired");
            return true;
        }
    }

    /** The server's acknowledgement survives renewal. Only this login may apply it locally. */
    public final class Post {
        private final Login owner;
        private final HttpResult result;
        private final boolean expired;

        private Post(Login owner, HttpResult result) {
            this.owner = owner;
            this.result = result;
            expired = result.status() == 401 && expire(owner, true);
        }

        public HttpResult result() { return result; }
        public boolean isCurrent() { return current(owner); }
        boolean expiredLogin() { return expired; }

        public void reportFailure(String fallback) {
            String reason = parseError(result.body(), fallback);
            apply(() -> status.accept(reason));
        }

        // Validate the acknowledgement even after renewal. A malformed reply is not success.
        public <T> T decode(String error, Function<JsonObject, T> parser) {
            try {
                return parser.apply(JsonParser.parseString(result.body()).getAsJsonObject());
            } catch (RuntimeException malformed) {
                apply(() -> status.accept(error));
                return null;
            }
        }

        public boolean apply(Runnable mutation) {
            return publish(owner, mutation);
        }
    }

    public Post post(String path, String body) {
        Login owner = generation();
        return new Post(owner, send(owner, "POST", path, body));
    }

    public HttpResult request(String method, String path, String body) {
        if ("POST".equals(method)) return post(path, body).result();
        return read(generation(), method, path, body);
    }

    HttpResult get(Login expected, String path) {
        return read(expected, "GET", path, null);
    }

    private HttpResult read(Login expected, String method, String path, String body) {
        HttpResult result = send(expected, method, path, body);
        if (closed) return new HttpResult(599, "{}");
        if (result.status() == 401) expire(expected, false);
        else if (!current(expected)) return new HttpResult(599, "{}");
        return result;
    }

    private HttpResult send(Login expected, String method, String path, String body) {
        if (!current(expected)) return new HttpResult(401, "{}");
        // A transport may complete despite cancellation. Preserve a received POST acknowledgement
        // for the caller. Post.apply and the read path separately reject obsolete local writes.
        return transport.send(method, path, body, expected.token, READ_TIMEOUT_MS, null);
    }

    HttpResponse<InputStream> openStream(Login expected) throws IOException, InterruptedException {
        if (!current(expected)) throw new IOException("Session expired");
        HttpResponse<InputStream> response = transport.openStream(expected.token);
        if (response.statusCode() == 401) expire(expected, false);
        return response;
    }

    public synchronized boolean ensure() {
        if (closed) return false;
        if (active()) return true;
        try {
            Account account = accountProvider.get();
            if (account == null) {
                status.accept("Messenger disabled");
                return false;
            }
            String lastFailure = "Session unavailable";
            for (int attempt = 0; attempt < SESSION_ATTEMPTS; attempt++) {
                if (closed || Thread.currentThread().isInterrupted()) return false;
                HttpClient.Version protocol = attempt == 1
                        ? HttpClient.Version.HTTP_2 : HttpClient.Version.HTTP_1_1;
                JsonObject body = new JsonObject();
                body.addProperty("clientId", account.clientId());
                body.addProperty("username", account.username());
                if (account.signer() != null) {
                    HttpResult challenge = transport.send("POST", "/api/chat/challenge", "{}", null,
                            SESSION_TIMEOUT_MS, protocol);
                    if (closed) return false;
                    if (challenge.status() == 200) {
                        String value = JsonParser.parseString(challenge.body()).getAsJsonObject()
                                .get("challenge").getAsString();
                        body.add("proof", account.signer().sign(value));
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
                    ChatUser identity = new ChatUser(user.get("id").getAsString(), usernameOf(user));
                    synchronized (publication) {
                        if (closed) return false;
                        onLogin.accept(identity);
                        login = new Login(nextToken);
                        status.accept("Online");
                    }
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
