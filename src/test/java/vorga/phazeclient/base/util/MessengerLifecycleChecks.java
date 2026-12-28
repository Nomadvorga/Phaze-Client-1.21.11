package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.model.NoticeKind;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static vorga.phazeclient.base.util.MessengerLoopback.*;

/** Real JDK HTTP and SSE on loopback. Pass a cycle count to main for a longer isolated soak. */
public final class MessengerLifecycleChecks {
    public static void main(String[] args) throws Exception {
        int cycles = args.length == 0 ? 24 : Integer.parseInt(args[0]);
        require(cycles > 0, "expected a positive cycle count");
        try (Server server = new Server()) {
            MessengerWireCases.run(server);
            stopDuringLogin(server);
            blockedSubscription(server);
            fallbackOrder(server);
            eventReplay(server);
            sameLoginReconnect(server);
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
                        require(service.isSynchronizing() && service.isConnected() == (pass == 1),
                                "partial fallback must keep SSE available and still report outstanding sync");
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
                require(server.refreshes.get() == batches + 2 && !service.isSynchronizing(),
                        "request avatars loaded twice or sync pending after fallback");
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

    private static void sameLoginReconnect(Server server) throws Exception {
        MessengerService service = server.service(5_000, FAST);
        int logins = server.logins.get();
        try {
            service.start();
            try (Exchange first = server.connect(service)) {
                server.holdBootstrap = true;
            }
            try (Exchange second = server.next("GET /api/chat/events")) {
                second.begin("text/event-stream", ": second\n\n");
                try (Exchange stale = server.next(SNAPSHOT)) {
                    require(!service.isConnected() && service.isSynchronizing(), "old snapshot made a new subscription ready");
                    second.close();
                    try (Exchange current = server.next("GET /api/chat/events")) {
                        current.begin("text/event-stream", PING);
                        until(() -> !service.getActivePings().isEmpty(), "live events blocked behind old bootstrap");
                        int batches = server.refreshes.get();
                        stale.reply(200, BOOTSTRAP.replace("\"Buddy\"", "\"Obsolete\""));
                        stale.close();
                        try (Exchange latest = server.next(SNAPSHOT)) {
                            require(!service.isConnected() && service.isSynchronizing(), "late snapshot marked its successor ready");
                            require(server.refreshes.get() == batches && service.getFriends().size() == 1
                                    && "Buddy".equals(service.getFriends().getFirst().username()),
                                    "superseded subscription replaced current friends or preloaded old avatars");
                            latest.reply(200, BOOTSTRAP);
                        }
                        until(() -> service.isConnected() && !service.isSynchronizing(), "current subscription never became ready");
                        require(server.logins.get() == logins + 1, "normal EOF forced a new login");
                        stop(service);
                        current.awaitDisconnect();
                    }
                }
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

}
