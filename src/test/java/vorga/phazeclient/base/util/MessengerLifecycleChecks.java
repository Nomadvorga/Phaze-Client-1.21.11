package vorga.phazeclient.base.util;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.NoticeKind;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;

/** Real JDK HTTP and SSE on loopback. Pass a cycle count to main for a longer isolated soak. */
public final class MessengerLifecycleChecks {
    private static final String GLOBAL = Conversation.GLOBAL_CONVERSATION_ID;
    private static final String TEAM = "abcdef0123456789abcdef0123456789";
    private static final String SNAPSHOT = "GET /api/chat/bootstrap?history=none";
    private static final String REQUEST = """
            event: friend_request
            data: {"request":{"id":8,"status":"pending","createdAt":1,"requester":{"id":"guest","username":"Guest"},
            data: "target":{"id":"local","username":"Local"}}}

            """;
    private static final String INVITE = """
            event: group_invite
            data: {"invite":{"id":9,"groupId":"other","groupName":"Test","inviter":{"id":"guest","username":"Guest"}}}

            """;
    private static final String LOGIN = """
            {"token":"fixture","user":{"id":"local","username":"Local"}}
            """;
    private static final String BOOTSTRAP = """
            {"friends":[{"id":"buddy","username":"Buddy","online":true}],"blocked":[],"blockedBy":[],
             "requests":[],"conversations":[],"groups":[{"id":"%s","name":"Team","ownerId":"local","members":[]}],
             "groupInvites":[],"privacy":{"shareServer":true},
             "messages":{},"global":{"messages":[]}}
            """.formatted(TEAM);
    private static final String ACK = """
            {"message":{"id":11,"senderId":"local","senderUsername":"Local","text":"sent","createdAt":1}}
            """;
    private static final String PING = """
            event: ping
            data: {"userId":"buddy","username":"Buddy","serverKey":"local","dimension":"world","x":1,"y":2,"z":3}

            """;
    private static final MessengerStream.Timing FAST = new MessengerStream.Timing(15_000, 25, 15, 0);

    public static void main(String[] args) throws Exception {
        int cycles = args.length == 0 ? 24 : Integer.parseInt(args[0]);
        require(cycles > 0, "expected a positive cycle count");
        try (Server server = new Server()) {
            bodyTimeout(server);
            headerTimeout(server);
            streamHeaders(server);
            streamLimits(server);
            stopDuringLogin(server);
            blockedSubscription(server);
            fallbackOrder(server);
            eventReplay(server);
            obsoleteSnapshot(server);
            obsoleteNotification(server);
            queuedReconnects(server);
            latePosts(server);
            idleTimeout(server);
            for (int i = 1; i <= cycles; i++) {
                try {
                    reconnectAndRelease(server);
                } catch (Exception | AssertionError failure) {
                    throw new AssertionError("reconnect cycle " + i, failure);
                }
            }
            server.verify();
        }
        System.out.println("Messenger lifecycle checks passed (" + cycles + " reconnect/release cycles)");
    }

    private static void bodyTimeout(Server server) throws Exception {
        // Partial HTTP body, no EOF. A timed-out mutation must never be replayed.
        MessengerHttp http = server.http(5_000);
        var result = CompletableFuture.supplyAsync(() -> http.send("POST", "/api/chat/global/messages",
                "{}", "fixture", 500, null));
        try (Exchange post = server.next("POST /api/chat/global/messages")) {
            post.begin("application/json", "{");
            require(result.get(5, TimeUnit.SECONDS).status() == 599, "body deadline did not fail the request");
            post.awaitDisconnect();
        }
        server.verify();
    }

    private static void headerTimeout(Server server) throws Exception {
        MessengerService service = server.service(500, FAST);
        try {
            service.start();
            try (Exchange stalled = server.next("GET /api/chat/events");
                 Exchange pending = server.next("GET /api/chat/events")) {
                require(!service.isConnected(), "a header timeout cannot publish a connection");
                stop(service);
                // A late 200 response cannot restart a subscription after shutdown.
                pending.tryLateResponse();
                stalled.tryLateResponse();
            }
        } finally {
            service.stop();
        }
        server.verify();
    }

    private static void streamHeaders(Server server) throws Exception {
        AtomicInteger subscriptions = new AtomicInteger();
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        try (var session = new MessengerSession(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), ignored -> {}, ignored -> {});
             var stream = new MessengerStream(session, ignored -> {}, retry -> subscriptions.incrementAndGet(),
                     (event, data) -> events.add(event + ":" + data), new MessengerStream.Timing(1_000, 25, 15, 0))) {
            stream.start();
            for (String type : new String[]{null, "text/html", "text/event-stream-extra", "text/event-stream"}) {
                try (Exchange response = server.next("GET /api/chat/events")) {
                    if (type != null) response.http.getResponseHeaders().set("Content-Type", type);
                    if ("text/event-stream".equals(type)) response.http.getResponseHeaders().set("Content-Encoding", "br");
                    response.reply(200, "event: invalid\ndata: rejected\n\n");
                }
            }
            // A peer that never finishes a gzip header must not block the next subscription.
            try (Exchange stalled = server.next("GET /api/chat/events")) {
                stalled.http.getResponseHeaders().set("Content-Encoding", "gzip");
                stalled.http.getResponseHeaders().set("Content-Type", "text/event-stream");
                stalled.http.sendResponseHeaders(200, 0);
                stalled.http.getResponseBody().write(0x1f);
                stalled.http.getResponseBody().flush();
                try (Exchange compressed = server.next("GET /api/chat/events")) {
                    stalled.awaitDisconnect();
                    require(subscriptions.get() == 0 && events.isEmpty() && !stream.isConnected(),
                            "invalid SSE headers published a subscription or delivered events");
                    compressed.beginGzip("event: sample\ndata: привет\n\n");
                    require("sample:привет".equals(events.poll(5, TimeUnit.SECONDS))
                                    && subscriptions.get() == 1 && stream.isConnected(),
                            "gzip SSE must deliver UTF-8 before the response ends");
                    stream.close();
                    compressed.awaitDisconnect();
                }
            }
        }
        server.verify();
    }

    private static void streamLimits(Server server) throws Exception {
        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        int lineLimit = 256 * 1024;
        int dataLimit = 1024 * 1024;
        String line = "data:" + "x".repeat(lineLimit - 5);
        String prefix = "event: sample\r\n" + (line + "\r\n").repeat(4);
        String boundary = prefix + "data:" + "y".repeat(dataLimit - 4 * (lineLimit - 5 + 1));
        try (var session = new MessengerSession(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), ignored -> {}, ignored -> {});
             var stream = new MessengerStream(session, ignored -> {}, retry -> {}, (event, data) -> events.add(data), FAST)) {
            stream.start();
            // Keep both offending responses open. The 15s idle timeout exceeds next()'s 6s deadline.
            try (Exchange longLine = server.next("GET /api/chat/events")) {
                longLine.beginGzip("event: sample\n" + line + "!");
                try (Exchange largeEvent = server.next("GET /api/chat/events")) {
                    longLine.awaitDisconnect();
                    largeEvent.beginGzip(boundary + "!\n");
                    try (Exchange exact = server.next("GET /api/chat/events")) {
                        largeEvent.awaitDisconnect();
                        require(events.isEmpty(), "over-limit data escaped the old connection");
                        exact.beginGzip(boundary + "\r\n\r\n");
                        String data = events.poll(5, TimeUnit.SECONDS);
                        require(data != null && data.length() == dataLimit && data.lines().count() == 5,
                                "valid data at the line and event limits must be delivered intact");
                    }
                }
            }
            try (Exchange live = server.next("GET /api/chat/events")) {
                live.begin("text/event-stream", "event: sample\rdata: one\r");
                live.write("\ndata: two\r\r");
                require("one\ntwo".equals(events.poll(5, TimeUnit.SECONDS)), "CR and CRLF framing after reconnect");
                stream.close();
                live.awaitDisconnect();
            }
        }
        server.verify();
    }

    private static void stopDuringLogin(Server server) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
        server.holdLogin = true;
        try {
            service.start();
            try (Exchange login = server.next("POST /api/chat/session")) {
                login.begin("application/json", "{");
                service.sendGlobal("waiting", results::add);
                service.sendGlobal("queued", results::add);
                stop(service);
                login.awaitDisconnect();
                require(List.copyOf(results).equals(List.of(false, false)), "login stop lost or repeated a completion");
            }
        } finally {
            server.holdLogin = false;
            service.stop();
        }
        server.verify();
    }

    private static void blockedSubscription(Server server) throws Exception {
        MessengerService service = server.service(12_000, FAST);
        int loads = server.bootstraps.get();
        int batches = server.refreshes.get();
        try {
            service.start();
            try (Exchange stalled = server.next("GET /api/chat/events")) {
                until(() -> server.refreshes.get() > batches, "blocked subscription prevented the HTTP fallback");
                require(!service.isConnected() && service.isFriend("buddy") && server.bootstraps.get() == loads + 1,
                        "fallback failed or published an SSE connection before headers");
                stalled.begin("text/event-stream", ": ready\n\n");
                until(() -> service.isConnected() && server.refreshes.get() >= batches + 2, "no resync after fallback");
                require(server.bootstraps.get() == loads + 2, "a late subscription repeated the snapshot");
                stop(service);
                stalled.awaitDisconnect();
            }
        } finally {
            service.stop();
        }
        server.verify();
    }

    private static void fallbackOrder(Server server) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        int batches = server.refreshes.get();
        server.holdBootstrap = true;
        try {
            service.start();
            try (Exchange live = server.next("GET /api/chat/events")) {
                live.begin("text/event-stream", ": ready\n\n");
                for (int pass = 0; pass < 2; pass++) {
                    try (Exchange bootstrap = server.next(SNAPSHOT)) {
                        bootstrap.reply(404, "{}");
                    }
                    // A malformed first part must not abandon the rest of the pass.
                    server.read("friends", pass == 0 ? "{" : "{\"friends\":[{\"id\":\"buddy\",\"username\":\"Buddy\"}]}");
                    server.read("friends/requests", "{\"requests\":[]}");
                    server.read("friends/blocked", "{\"blocked\":[]}");
                    server.read("conversations", "{\"conversations\":[]}");
                    server.read("groups", "{\"groups\":[],\"invites\":[]}");
                    server.read("global/messages?limit=20", "{\"messages\":[]}");
                }
                until(() -> service.isConnected() && service.isFriend("buddy") && server.refreshes.get() >= batches + 2,
                        "ordered fallback did not recover within the same subscription");
                require(server.refreshes.get() == batches + 2, "request avatars loaded twice during fallback");
                stop(service);
                live.awaitDisconnect();
            }
        } finally {
            server.holdBootstrap = false;
            service.stop();
        }
        server.verify();
    }

    private static void eventReplay(Server server) throws Exception {
        BlockingQueue<NoticeKind> notices = new LinkedBlockingQueue<>();
        BlockingQueue<List<String>> batches = new LinkedBlockingQueue<>();
        MessengerPlatform platform = new MessengerPlatform(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), names -> {
                    List<String> batch = new ArrayList<>();
                    names.forEach(batch::add);
                    batches.add(batch);
                    if (batch.equals(List.of("Guest"))) throw new IllegalStateException("avatar cache unavailable");
                }, () -> 17);
        MessengerService service = new MessengerService(platform, FAST);
        service.setNoticeListener(notice -> notices.add(notice.kind()));
        int loads = server.bootstraps.get();
        server.holdBootstrap = true;
        try {
            service.start();
            try (Exchange live = server.next("GET /api/chat/events")) {
                require(server.bootstraps.get() == loads && service.getOnlineCount() == 17, "platform or subscription order");
                live.begin("text/event-stream", ": ready\n\n");
                try (Exchange snapshot = server.next(SNAPSHOT)) {
                    live.write("event: message\ndata: {\n\n" + (REQUEST + INVITE + message(42)).repeat(2) + PING);
                    until(() -> !service.getActivePings().isEmpty(), "events were blocked by the pending snapshot");
                    require(!service.isConnected() && service.getRequests().size() == 1
                            && service.getGroupInvites().size() == 1 && service.getGlobalMessages().size() == 1,
                            "duplicates reached the roster or history before the snapshot");
                    snapshot.reply(200, BOOTSTRAP);
                }
                until(() -> service.isConnected() && batches.size() >= 2, "snapshot did not finish");
                require(service.getRequests().size() == 1 && service.getGroupInvites().size() == 1
                                && service.getGlobalMessages().size() == 1 && service.isFriend("buddy"),
                        "late snapshot overwrote concurrent events");
                require(batches.size() == 2 && batches.remove().equals(List.of("Guest"))
                                && batches.remove().equals(List.of("Local", "Buddy", "Guest")),
                        "duplicate avatar loads or missing snapshot names");
                live.write("""
                        event: friend_request
                        data: {"removedId":8}

                        event: group_invite
                        data: {"removedId":9}

                        event: message_delete
                        data: {"conversationId":"%s","messageId":42}

                        event: group
                        data: {"action":"removed","groupId":"%s"}

                        """.formatted(GLOBAL, TEAM) + REQUEST + INVITE + message(42)
                        + message(43).replace(GLOBAL, TEAM) + message(44));
                until(() -> service.getGlobalMessages().stream().anyMatch(row -> row.id() == 44), "stream stopped on replay");
                require(service.getRequests().isEmpty() && service.getGroupInvites().isEmpty()
                                && service.getGlobalMessages().size() == 1 && service.getMessages(TEAM).isEmpty()
                                && service.getGroup(TEAM) == null && batches.isEmpty(), "removed data revived by a late frame");
                until(() -> notices.size() >= 4, "missing notice after replay");
                require(List.copyOf(notices).equals(List.of(NoticeKind.FRIEND_REQUEST, NoticeKind.GROUP_INVITE,
                        NoticeKind.MENTION, NoticeKind.MENTION)), "snapshot replay or duplicate SSE repeated side effects");
                stop(service);
                live.awaitDisconnect();
            }
        } finally {
            server.holdBootstrap = false;
            service.stop();
        }
        server.verify();
    }

    private static void obsoleteSnapshot(Server server) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        int loads = server.bootstraps.get();
        int batches = server.refreshes.get();
        server.holdBootstrap = true;
        try {
            service.start();
            try (Exchange initial = server.next("GET /api/chat/events")) {
                initial.begin("text/event-stream", ": ready\n\n");
                try (Exchange snapshot = server.next(SNAPSHOT)) {
                    initial.close();
                    try (Exchange expired = server.next("GET /api/chat/events")) {
                        expired.reply(401, "{}");
                    }
                    try (Exchange renewed = server.next("GET /api/chat/events")) {
                        server.holdBootstrap = false;
                        service.reportBlocked("renewed");
                        snapshot.reply(200, BOOTSTRAP);
                        snapshot.close();
                        CompletableFuture<Boolean> sent = new CompletableFuture<>();
                        service.sendGlobal("barrier", sent::complete);
                        try (Exchange barrier = server.next("POST /api/chat/global/messages")) {
                            require(server.bootstraps.get() == loads + 1 && server.refreshes.get() == batches
                                            && service.getGroups().isEmpty() && service.getFriends().isEmpty()
                                            && !service.isSharingServer() && "renewed".equals(service.getStatus()),
                                    "obsolete bootstrap published, preloaded avatars or retried on the new login");
                            barrier.reply(201, ACK);
                        }
                        require(sent.get(5, TimeUnit.SECONDS), "new login cannot send");
                        renewed.begin("text/event-stream", ": ready\n\n");
                        until(() -> service.isConnected() && server.refreshes.get() > batches, "no current snapshot");
                        require(server.bootstraps.get() == loads + 2 && service.getGroup(TEAM) != null, "extra bootstrap");
                        stop(service);
                        renewed.awaitDisconnect();
                    }
                }
            }
        } finally {
            server.holdBootstrap = false;
            service.stop();
        }
        server.verify();
    }

    private static void obsoleteNotification(Server server) throws Exception {
        CompletableFuture<Void> blocked = new CompletableFuture<>(), release = new CompletableFuture<>();
        AtomicInteger notices = new AtomicInteger();
        MessengerService service = new MessengerService(server.http(5_000),
                () -> new MessengerSession.Account("fixture", "Local", null), names -> {
                    if (names.equals(List.of("Guest"))) {
                        blocked.complete(null);
                        release.join();
                    } else server.refreshes.incrementAndGet();
                }, FAST);
        service.setNoticeListener(notice -> notices.incrementAndGet());
        try {
            service.start();
            try (Exchange first = server.connect(service)) {
                first.write(REQUEST + message(3));
                blocked.get(5, TimeUnit.SECONDS);
                CompletableFuture<Boolean> denied = new CompletableFuture<>();
                service.sendGlobal("expire", denied::complete);
                try (Exchange post = server.next("POST /api/chat/global/messages")) {
                    post.reply(401, "{}");
                }
                require(!denied.get(5, TimeUnit.SECONDS), "slow avatar callback blocked login expiry");
                service.refreshTeammatesAsync();
                until(() -> service.getTeammates().contains("buddy"), "new login blocked by avatar callback");
                release.complete(null);
                first.awaitDisconnect();
            }
            try (Exchange live = server.connect(service)) {
                live.write(message(4) + PING);
                until(() -> !service.getActivePings().isEmpty(), "replacement stream not delivering");
                require(notices.get() == 1 && service.getRequests().isEmpty(), "notice crossed login while loading avatars");
                stop(service);
                live.awaitDisconnect();
            }
        } finally {
            release.complete(null);
            service.stop();
        }
        server.verify();
    }

    private static void queuedReconnects(Server server) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        try {
            service.start();
            try (Exchange first = server.connect(service)) {
                int loads = server.bootstraps.get();
                int batches = server.refreshes.get();
                CompletableFuture<Boolean> sent = new CompletableFuture<>();
                service.sendGlobal("held", sent::complete);
                try (Exchange pending = server.next("POST /api/chat/global/messages")) {
                    first.close();
                    try (Exchange obsolete = server.next("GET /api/chat/events")) {
                        obsolete.begin("text/event-stream", PING);
                        until(() -> !service.getActivePings().isEmpty(), "missing intervening subscription");
                    }
                    try (Exchange live = server.next("GET /api/chat/events")) {
                        live.begin("text/event-stream", message(41));
                        until(() -> !service.getGlobalMessages().isEmpty(), "latest subscription not active");
                        pending.reply(201, ACK);
                        pending.close();
                        require(sent.get(5, TimeUnit.SECONDS), "blocked send failed");
                        until(() -> server.refreshes.get() > batches, "latest snapshot not loaded");
                        require(server.bootstraps.get() == loads + 1, "superseded subscription queued a second snapshot");
                        stop(service);
                        live.awaitDisconnect();
                    }
                }
            }
        } finally {
            service.stop();
        }
        server.verify();
    }

    private static void latePosts(Server server) throws Exception {
        BiConsumer<MessengerService, Consumer<Boolean>> send = (service, done) -> service.sendGlobal("sent", done);
        latePost(server, "/api/chat/global/messages", send, 201, ACK, true);
        latePost(server, "/api/chat/global/messages", send, 201, "{\"message\":{\"id\":11}}", false);
        latePost(server, "/api/chat/groups/" + TEAM + "/leave", (service, done) -> service.leaveGroup(TEAM, done),
                200, "{}", true);
        latePost(server, "/api/chat/friends/remove", (service, done) -> service.removeFriend("buddy", done),
                200, "{}", true);
        latePost(server, "/api/chat/me/privacy", (service, done) -> service.setShareServer(false, done),
                200, "{\"privacy\":{\"shareServer\":false}}", true);
        latePost(server, "/api/chat/friends/requests", (service, done) -> service.sendFriendRequest("other", done),
                201, "{\"status\":\"pending\"}", true);
        latePost(server, "/api/chat/friends/requests", (service, done) -> service.sendFriendRequest("other", done),
                401, "{}", false);
    }

    private static void latePost(Server server, String path, BiConsumer<MessengerService, Consumer<Boolean>> action,
                                 int code, String body, boolean expected) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
        int logins = server.logins.get();
        try {
            service.start();
            try (Exchange first = server.connect(service)) {
                action.accept(service, results::add);
                try (Exchange pending = server.next("POST " + path)) {
                    first.close();
                    try (Exchange expired = server.next("GET /api/chat/events")) {
                        expired.reply(401, "{}");
                    }
                    // Delay the next bootstrap until we can see the effect of the old response alone.
                    try (Exchange renewed = server.next("GET /api/chat/events")) {
                        require(server.logins.get() == logins + 2, "expected renewal while the POST was pending");
                        service.reportBlocked("new session");
                        pending.reply(code, body);
                        pending.close();
                        require(Boolean.valueOf(expected).equals(results.poll(5, TimeUnit.SECONDS)), "wrong ACK for " + path);
                        require(service.getGlobalMessages().isEmpty() && service.isSharingServer()
                                        && service.getGroup(TEAM) != null && service.isFriend("buddy")
                                        && !service.hasSentFriendRequest("other") && "new session".equals(service.getStatus()),
                                "old POST changed the new session: " + path);
                        int previous = server.refreshes.get();
                        renewed.begin("text/event-stream", ": ready\n\n");
                        until(() -> service.isConnected() && server.refreshes.get() > previous, "renewal lost after " + path);
                        service.sendGlobal("sent", results::add);
                        try (Exchange current = server.next("POST /api/chat/global/messages")) {
                            current.reply(201, ACK);
                        }
                        require(Boolean.TRUE.equals(results.poll(5, TimeUnit.SECONDS)) && service.getGlobalMessages().size() == 1,
                                "current response was not applied after " + path);
                        stop(service);
                        renewed.awaitDisconnect();
                    }
                }
            }
            require(results.isEmpty() && server.logins.get() == logins + 2, "duplicate completion or login for " + path);
        } finally {
            service.stop();
        }
        server.verify();
    }

    private static void idleTimeout(Server server) throws Exception {
        MessengerService service = server.service(5_000, new MessengerStream.Timing(500, 20, 15, 0));
        CompletableFuture<Void> resume = new CompletableFuture<>();
        AtomicInteger notices = new AtomicInteger();
        service.setNoticeListener(notice -> {
            notices.incrementAndGet();
            resume.join();
        });
        try {
            service.start();
            try (Exchange idle = server.connect(service)) {
                idle.write(message(1) + message(2));
                until(() -> notices.get() == 1, "first event not delivered");
                until(() -> !service.isConnected(), "idle stream stayed online");
                idle.awaitDisconnect();
                resume.complete(null);
            }
            try (Exchange next = server.connect(service)) {
                next.write(message(3));
                until(() -> notices.get() >= 2, "no event after idle reconnect");
                require(notices.get() == 2 && service.getGlobalMessages().getLast().id() == 3,
                        "buffered event escaped the timed-out connection");
                // This time the reader itself is blocked in read().
                try (Exchange resumed = server.connect(service)) {
                    next.awaitDisconnect();
                    stop(service);
                    resumed.awaitDisconnect();
                }
            }
        } finally {
            resume.complete(null);
            service.stop();
        }
        server.verify();
    }

    private static void reconnectAndRelease(Server server) throws Exception {
        int logins = server.logins.get();
        int bootstraps = server.bootstraps.get();
        MessengerService service = server.service(5_000, FAST);
        CompletableFuture<Void> resume = new CompletableFuture<>();
        AtomicInteger notices = new AtomicInteger();
        service.setNoticeListener(notice -> {
            if (notices.incrementAndGet() == 2) resume.join();
        });
        try {
            service.start();
            service.start();
            try (Exchange initial = server.connect(service)) {
                initial.write(message(1) + "event: message\ndata: {");
                until(() -> notices.get() == 1, "initial SSE event missing");
            }
            try (Exchange rejected = server.next("GET /api/chat/events")) {
                require(!service.isConnected() && "Messenger reconnecting".equals(service.getStatus()),
                        "EOF left the service online");
                rejected.reply(401, "{}");
            }
            try (Exchange renewed = server.connect(service)) {
                require(server.logins.get() == logins + 2, "SSE 401 did not renew the session exactly once");
                renewed.write(message(2) + message(3));
                until(() -> notices.get() == 2, "missing event after renewal");
                CompletableFuture<Boolean> expired = new CompletableFuture<>();
                service.sendGlobal("expire", expired::complete);
                try (Exchange post = server.next("POST /api/chat/global/messages")) {
                    post.reply(401, "{}");
                }
                require(!expired.get(5, TimeUnit.SECONDS) && !service.isConnected(), "HTTP 401 left SSE active");
                service.refreshTeammatesAsync();
                until(() -> service.getTeammates().contains("buddy"), "HTTP login did not recover");
                require(!service.isConnected(), "reused token revived the old connection");
                resume.complete(null);
                renewed.awaitDisconnect();
            }
            try (Exchange live = server.connect(service)) {
                live.write(PING + message(4));
                until(() -> notices.get() >= 3, "no events after reconnect");
                require(notices.get() == 3 && service.getGlobalMessages().getLast().id() == 4,
                        "old event delivered across login generations");
                require(server.bootstraps.get() == bootstraps + 3 && server.logins.get() == logins + 3,
                        "expected one bootstrap per live subscription and one login per generation");
                service.selectConversation(GLOBAL);
                require(service.isSharingServer() && service.getActivePings().size() == 1 && service.isUserOnline("buddy"),
                        "missing session data before release");
                BlockingQueue<Boolean> results = new LinkedBlockingQueue<>();
                service.sendGlobal("in flight", results::add);
                try (Exchange pending = server.next("POST /api/chat/global/messages")) {
                    pending.begin("application/json", "{");
                    service.sendGlobal("queued", results::add);
                    stop(service);
                    pending.awaitDisconnect();
                    live.awaitDisconnect();
                    require(results.size() == 2 && !results.remove() && !results.remove(),
                            "stop must fail both sends exactly once");
                }
            }
        } finally {
            resume.complete(null);
            service.stop();
        }
        server.verify();
    }

    private static void stop(MessengerService service) throws Exception {
        CompletableFuture.runAsync(service::stop).get(3, TimeUnit.SECONDS);
        service.stop();
        service.start();
        until(() -> Thread.getAllStackTraces().keySet().stream().noneMatch(thread ->
                thread.isAlive() && thread.getName().startsWith("phaze-messenger-")), "messenger worker leaked");
        require(!service.isConnected() && "Offline".equals(service.getStatus()) && service.getCurrentUser() == null
                && service.getSelectedConversation() == null && service.getActivePings().isEmpty()
                && service.getGroups().isEmpty() && service.getGlobalMessages().isEmpty() && service.getFriends().isEmpty() && !service.isSharingServer()
                && !service.isUserOnline("buddy") && service.getTeammates().isEmpty(), "session data survived stop");
    }

    private static String message(long id) {
        return """
                event: message
                data: {"conversationId":"%s",
                data: "message":{"id":%d,"senderId":"buddy","senderUsername":"Buddy","text":"@Local привет","createdAt":1}}

                """.formatted(GLOBAL, id);
    }

    private static final class Server implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
        private final BlockingQueue<Exchange> pending = new LinkedBlockingQueue<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final AtomicInteger logins = new AtomicInteger();
        private final AtomicInteger bootstraps = new AtomicInteger();
        private final AtomicInteger refreshes = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private volatile boolean holdLogin;
        private volatile boolean holdBootstrap;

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

        void handle(HttpExchange request) {
            active.incrementAndGet();
            try (request) {
                String path = request.getRequestMethod() + " " + request.getRequestURI();
                String body = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                boolean sse = path.equals("GET /api/chat/events");
                require(List.of(sse ? "identity" : "gzip").equals(request.getRequestHeaders().get("Accept-Encoding")),
                        "unexpected compression negotiation for " + path);
                Exchange exchange = new Exchange(request);
                String authorization = request.getRequestHeaders().getFirst("Authorization");
                if (path.equals("POST /api/chat/session")) {
                    var login = JsonParser.parseString(body).getAsJsonObject();
                    require(authorization == null && login.size() == 2 && "fixture".equals(login.get("clientId").getAsString())
                            && "Local".equals(login.get("username").getAsString()), "unexpected login data");
                    logins.incrementAndGet();
                    if (holdLogin) hold(exchange);
                    else exchange.reply(201, LOGIN);
                    return;
                }
                require("Bearer fixture".equals(authorization), "missing fixture authorization");
                switch (path) {
                    case SNAPSHOT -> {
                        bootstraps.incrementAndGet();
                        if (holdBootstrap) hold(exchange);
                        else exchange.reply(200, BOOTSTRAP);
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
    private static final class Exchange implements AutoCloseable {
        private final HttpExchange http;
        private final CountDownLatch done = new CountDownLatch(1);

        Exchange(HttpExchange http) { this.http = http; }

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

    private static void until(BooleanSupplier ready, String failure) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ready.getAsBoolean()) {
            require(System.nanoTime() < deadline, failure);
            Thread.sleep(5);
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
