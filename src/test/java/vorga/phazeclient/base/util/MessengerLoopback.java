package vorga.phazeclient.base.util;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.model.Conversation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPOutputStream;

/** Production JDK transport against a scripted localhost peer. No external service or game credentials. */
final class MessengerLoopback {
    private MessengerLoopback() {}

    static final String GLOBAL = Conversation.GLOBAL_CONVERSATION_ID;
    static final String TEAM = "abcdef0123456789abcdef0123456789";
    static final String SNAPSHOT = "GET /api/chat/bootstrap?history=none";
    static final String REQUEST = """
            event: friend_request
            data: {"request":{"id":8,"status":"pending","createdAt":1,"requester":{"id":"guest","username":"Guest"},
            data: "target":{"id":"local","username":"Local"}}}

            """;
    static final String INVITE = """
            event: group_invite
            data: {"invite":{"id":9,"groupId":"other","groupName":"Test","inviter":{"id":"guest","username":"Guest"}}}

            """;
    static final String LOGIN = """
            {"token":"fixture","user":{"id":"local","username":"Local"}}
            """;
    private static final String BUDDY_LOGIN = """
            {"token":"buddy-fixture","user":{"id":"buddy","username":"Buddy"}}
            """;
    static final String BOOTSTRAP = """
            {"friends":[{"id":"buddy","username":"Buddy","online":true}],"blocked":[],"blockedBy":[],
             "requests":[],"conversations":[],"groups":[{"id":"%s","name":"Team","ownerId":"local","members":[]}],
             "groupInvites":[],"privacy":{"shareServer":true},
             "messages":{},"global":{"messages":[]}}
            """.formatted(TEAM);
    static final String ACK = """
            {"message":{"id":11,"senderId":"local","senderUsername":"Local","text":"sent","createdAt":1}}
            """;
    static final String PING = """
            event: ping
            data: {"userId":"buddy","username":"Buddy","serverKey":"local","dimension":"world","x":1,"y":2,"z":3}

            """;
    static final MessengerStream.Timing FAST = new MessengerStream.Timing(15_000, 25, 15, 0);

    static void stop(MessengerService service) throws Exception {
        CompletableFuture.runAsync(service::stop).get(3, TimeUnit.SECONDS);
        service.stop();
        service.start();
        until(() -> Thread.getAllStackTraces().keySet().stream().noneMatch(thread ->
                thread.isAlive() && thread.getName().startsWith("phaze-messenger-")), "messenger worker leaked");
        require(!service.isConnected() && !service.isSynchronizing() && "Offline".equals(service.getStatus()) && service.getCurrentUser() == null
                && service.getSelectedConversation() == null && service.getActivePings().isEmpty()
                && service.getGroups().isEmpty() && service.getGlobalMessages().isEmpty() && service.getFriends().isEmpty() && !service.isSharingServer()
                && !service.isUserOnline("buddy") && service.getTeammates().isEmpty(), "session data survived stop");
    }

    static String message(long id) {
        return """
                event: message
                data: {"conversationId":"%s",
                data: "message":{"id":%d,"senderId":"buddy","senderUsername":"Buddy","text":"@Local привет","createdAt":1}}

                """.formatted(GLOBAL, id);
    }

    static final class Server implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
        private final BlockingQueue<Exchange> pending = new LinkedBlockingQueue<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        final AtomicInteger logins = new AtomicInteger();
        final AtomicInteger bootstraps = new AtomicInteger();
        final AtomicInteger refreshes = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private volatile boolean paired;
        volatile boolean holdLogin;
        volatile boolean holdBootstrap;

        Server() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(handlers);
            server.createContext("/", this::handle);
            server.start();
        }

        MessengerHttp http(int timeout) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            return new MessengerHttp(() -> base, timeout);
        }

        MessengerService service(int timeout, MessengerStream.Timing timing) {
            return new MessengerService(http(timeout), () -> new MessengerSession.Account("fixture", "Local", null),
                    ignored -> refreshes.incrementAndGet(), timing);
        }

        MessengerService buddy() {
            paired = true;
            return new MessengerService(http(5_000), () -> new MessengerSession.Account("buddy-fixture", "Buddy", null),
                    ignored -> refreshes.incrementAndGet(), FAST);
        }

        void handle(HttpExchange request) {
            active.incrementAndGet();
            try (request) {
                String path = request.getRequestMethod() + " " + request.getRequestURI();
                String body = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                boolean sse = path.equals("GET /api/chat/events");
                require(List.of(sse ? "identity" : "gzip").equals(request.getRequestHeaders().get("Accept-Encoding")),
                        "unexpected compression negotiation for " + path);
                Exchange exchange = new Exchange(request, body);
                String authorization = request.getRequestHeaders().getFirst("Authorization");
                if (path.equals("POST /api/chat/session")) {
                    var login = JsonParser.parseString(body).getAsJsonObject();
                    boolean buddy = paired && "Buddy".equals(login.get("username").getAsString());
                    require(authorization == null && login.size() == 2
                            && (buddy ? "buddy-fixture" : "fixture").equals(login.get("clientId").getAsString())
                            && (buddy ? "Buddy" : "Local").equals(login.get("username").getAsString()), "unexpected login data");
                    logins.incrementAndGet();
                    if (holdLogin) hold(exchange);
                    else exchange.reply(201, buddy ? BUDDY_LOGIN : LOGIN);
                    return;
                }
                boolean buddy = paired && "Bearer buddy-fixture".equals(authorization);
                require(buddy || "Bearer fixture".equals(authorization), "missing fixture authorization");
                switch (path) {
                    case SNAPSHOT -> {
                        bootstraps.incrementAndGet();
                        if (holdBootstrap) hold(exchange);
                        else exchange.reply(200, buddy ? BOOTSTRAP.replace("\"buddy\"", "\"local\"")
                                .replace("\"Buddy\"", "\"Local\"") : BOOTSTRAP);
                    }
                    case "GET /api/chat/friends", "GET /api/chat/friends/requests", "GET /api/chat/friends/blocked",
                            "GET /api/chat/conversations", "GET /api/chat/groups", "GET /api/chat/global/messages?limit=20"
                            -> hold(exchange);
                    case "GET /api/chat/teammates" -> exchange.reply(200, "{\"usernames\":[\"Buddy\"]}");
                    case "GET /api/chat/events", "POST /api/chat/global/messages", "POST /api/chat/me/privacy",
                            "POST /api/chat/friends/requests", "POST /api/chat/groups/" + TEAM + "/leave",
                            "POST /api/chat/friends/remove" -> {
                        if (path.startsWith("GET")) require("text/event-stream".equals(request.getRequestHeaders()
                                .getFirst("Accept")), "missing SSE header");
                        hold(exchange);
                    }
                    default -> throw new AssertionError("unexpected request " + path);
                }
            } catch (Exception | AssertionError problem) {
                failure.compareAndSet(null, problem);
            } finally {
                active.decrementAndGet();
            }
        }

        void read(String route, String body) throws Exception {
            try (Exchange request = next("GET /api/chat/" + route)) {
                request.reply(200, body);
            }
        }

        private void hold(Exchange exchange) throws InterruptedException {
            pending.add(exchange);
            require(exchange.done.await(15, TimeUnit.SECONDS), "server exchange was never released");
        }

        Exchange next(String expected) throws Exception {
            Exchange exchange = pending.poll(6, TimeUnit.SECONDS);
            checkServer();
            require(exchange != null, "missing " + expected);
            String actual = exchange.http.getRequestMethod() + " " + exchange.http.getRequestURI();
            require(actual.equals(expected), "expected " + expected + ", received " + actual);
            return exchange;
        }

        Exchange connect(MessengerService service) throws Exception {
            Exchange exchange = next("GET /api/chat/events");
            int previous = refreshes.get();
            exchange.begin("text/event-stream", ": ready\r\n\r\n");
            until(() -> service.isConnected() && refreshes.get() > previous, "subscription did not resync");
            return exchange;
        }

        void verify() throws Exception {
            require(pending.isEmpty(), "unexpected retry");
            until(() -> active.get() == 0, "server still handling requests");
            checkServer();
        }

        private void checkServer() {
            if (failure.get() != null) throw new AssertionError("loopback server failed", failure.get());
        }

        @Override public void close() {
            server.stop(0);
            handlers.shutdownNow();
            handlers.close();
        }
    }

    /** Keep the handler alive until the test releases the response or observes cancellation on the wire. */
    static final class Exchange implements AutoCloseable {
        final HttpExchange http;
        final String body;
        private final CountDownLatch done = new CountDownLatch(1);

        Exchange(HttpExchange http, String body) {
            this.http = http;
            this.body = body;
        }

        void begin(String type, String first) throws IOException {
            http.getResponseHeaders().set("Content-Type", type);
            http.sendResponseHeaders(200, 0);
            write(first);
        }

        void beginGzip(String frame) throws IOException {
            http.getResponseHeaders().set("Content-Type", "Text/Event-Stream; charset=UTF-8");
            http.getResponseHeaders().set("Content-Encoding", "GZip");
            http.sendResponseHeaders(200, 0);
            // Sync-flush without a trailer. Delivery and limit enforcement must not wait for EOF.
            var bytes = new ByteArrayOutputStream();
            try (var gzip = new GZIPOutputStream(bytes, true)) {
                gzip.write(frame.getBytes(StandardCharsets.UTF_8));
                gzip.flush();
                bytes.writeTo(http.getResponseBody());
                http.getResponseBody().flush();
            }
        }

        void write(String frame) throws IOException {
            http.getResponseBody().write(frame.getBytes(StandardCharsets.UTF_8));
            http.getResponseBody().flush();
        }

        void reply(int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            http.sendResponseHeaders(status, bytes.length);
            http.getResponseBody().write(bytes);
        }

        void tryLateResponse() {
            try {
                begin("text/event-stream", message(9));
            } catch (IOException disconnected) {
                // Cancellation may already have reached the server.
            }
        }

        void awaitDisconnect() throws Exception {
            until(() -> {
                try {
                    write(": probe\n\n");
                    return false;
                } catch (IOException disconnected) {
                    return true;
                }
            }, "client left response socket open");
        }

        @Override public void close() { done.countDown(); }
    }

    static void until(BooleanSupplier ready, String failure) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ready.getAsBoolean()) {
            require(System.nanoTime() < deadline, failure);
            Thread.sleep(5);
        }
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
