package vorga.phazeclient.base.util;

import com.google.gson.JsonParser;
import vorga.phazeclient.implement.messenger.ChatRoster;
import vorga.phazeclient.implement.messenger.MessengerRequests;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.ReadReceipts;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.Notice;
import vorga.phazeclient.implement.messenger.model.NoticeKind;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

public final class MessengerConsistencyChecks {
    private static final String CHAT = "abcdef0123456789abcdef0123456789";
    private static final String INVITE = """
            {"id":4,"groupId":"%s","groupName":"Squad","inviter":{"id":"bob","username":"Bob"}}
            """.formatted(CHAT);
    private static final String GROUP = """
            {"id":"%s","name":"Squad","ownerId":"me","members":[]}
            """.formatted(CHAT);
    private static final HttpResult FAILURE = new HttpResult(503, "{}");
    private static final HttpResult OK = new HttpResult(200, "{}");
    private static final HttpResult SHARING = new HttpResult(200, "{\"privacy\":{\"shareServer\":true}}");

    public static void main(String[] args) throws Exception {
        readCoalescing();
        readReconnectDuringPost(false, false);
        readReconnectDuringPost(true, false);
        readReconnectDuringPost(false, true);
        readRecovery();
        staleTeammates();
        stoppedActions();
        cancelledTimer();
        stopDuringLogin();
        stopDuringAcknowledgement();
        deleteBeforeAcknowledgement();
        renewalBeforePublication();
        stopDuringStream();
        delayedLoginResponse(401);
        delayedLoginResponse(200);
        renewedStream();
        directConversationOwnership();
        directConversationRemoval();
        privacyWrites();
        groupFailures();
        for (GroupRemoval order : GroupRemoval.values()) removedGroupAcknowledgement(order);
        pointWritesAcrossRejoin();
        pointPreviews(false);
        pointPreviews(true);
        deleteBeforeHistory(false);
        deleteBeforeHistory(true);
        delayedSnapshot(false);
        delayedSnapshot(true);
        partialSnapshots();
        malformedBootstrap();
        pagePriority();
        retryHistory(false);
        retryHistory(true);
        malformedHistory();
        friendOrder();
        outgoingFriendRequests();
        declinedBeforeOutgoing(true);
        declinedBeforeOutgoing(false);
        incomingFriendRequests();
        System.out.println("Messenger consistency checks passed");
    }

    private static MessengerSession.Account account() {
        return new MessengerSession.Account("fixture", "Me", null);
    }

    private static MessengerService service(Api api) {
        return new MessengerService(api, MessengerConsistencyChecks::account, ignored -> {}, MessengerStream.Timing.DEFAULT);
    }

    private static void readCoalescing() {
        Queue<Runnable> tasks = new ArrayDeque<>();
        List<Long> sent = new ArrayList<>();
        ReadReceipts receipts = new ReadReceipts(tasks::add, (chat, sequence) -> {
            sent.add(sequence);
            return sent.size() > 1;
        });
        receipts.mark(CHAT, 4L);
        receipts.mark(CHAT, 6L);
        receipts.mark(CHAT, 5L);
        tasks.remove().run();
        require(tasks.isEmpty() && sent.equals(List.of(6L)), "reads coalesce to the latest sequence without a busy retry");
        receipts.retryPending();
        tasks.remove().run();
        receipts.retryPending();
        require(tasks.isEmpty() && sent.equals(List.of(6L, 6L)), "reconnect retries only unconfirmed reads");
        receipts.mark(CHAT, 7L);
        receipts.forget(CHAT);
        tasks.remove().run();
        require(sent.size() == 2, "a removed group discards queued reads");
    }

    private static void readReconnectDuringPost(boolean accepted, boolean forget) {
        Queue<Runnable> tasks = new ArrayDeque<>(), duringPost = new ArrayDeque<>();
        List<Long> sent = new ArrayList<>();
        ReadReceipts receipts = new ReadReceipts(tasks::add, (chat, sequence) -> {
            sent.add(sequence);
            if (!duringPost.isEmpty()) duringPost.remove().run();
            return accepted;
        });
        duringPost.add(() -> {
            receipts.retryPending();
            receipts.retryPending();
            if (forget) receipts.forget(CHAT);
        });
        receipts.mark(CHAT, 6L);
        tasks.remove().run();
        if (accepted || forget) {
            require(tasks.isEmpty() && sent.equals(List.of(6L)),
                    "a reconnect cannot repeat an accepted receipt or revive a forgotten chat");
        } else {
            require(tasks.size() == 1, "reconnects during a failed POST must schedule one retry");
            receipts.retryPending(); // Already queued, before the retry starts.
            tasks.remove().run();
            require(tasks.isEmpty() && sent.equals(List.of(6L, 6L)),
                    "a failed retry waits for another reconnect without spinning");
        }
    }

    private static void staleTeammates() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            drain(service);
            api.snapshot = () -> new HttpResult(200, """
                    {"friends":[],"requests":[],"blocked":[],"blockedBy":[],"groups":[%s],"groupInvites":[],
                     "conversations":[],"global":{"messages":[]},"messages":{}}
                    """.formatted(GROUP));
            require(service.bootstrap(), "group fixture bootstrapped");
            api.teammates = () -> {
                entered.countDown();
                await(release);
                return new HttpResult(200, "{\"usernames\":[\"Old\"]}");
            };
            service.refreshTeammatesAsync();
            await(entered);
            service.refreshTeammatesAsync();
            service.clearTeammates();
            release.countDown();
            drain(service);
            require(service.getTeammates().isEmpty() && api.teamReads.get() == 1,
                    "world exit discards stale responses and in-flight refreshes coalesce");
            api.teammates = () -> new HttpResult(200, "{\"usernames\":[\"New\"]}");
            service.refreshTeammatesAsync();
            drain(service);
            require(service.getTeammates().equals(java.util.Set.of("new")), "new world can refresh independently");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void stoppedActions() {
        MessengerService service = service(new Api());
        AtomicInteger failures = new AtomicInteger();
        java.util.function.Consumer<Boolean> callback = success -> {
            require(Boolean.FALSE.equals(success), "unavailable action cannot report success");
            failures.incrementAndGet();
        };
        service.unblockUser(" ", callback);
        service.stop();
        service.unblockUser("bob", callback);
        service.cancelFriendRequest(1L, callback);
        service.declineFriendRequest(2L, callback);
        service.selectConversation(CHAT);
        service.refreshRequestsAsync();
        service.acceptFriendRequest(3L);
        service.blockUser("bob");
        service.stop();
        require(failures.get() == 4, "invalid or stopped actions release each pending UI exactly once");
    }

    private static void cancelledTimer() {
        try (var session = new MessengerSession(new Api(), MessengerConsistencyChecks::account, ignored -> {}, ignored -> {});
             var requests = new MessengerRequests(session, ignored -> {})) {
            var timer = requests.schedule(() -> { throw new AssertionError("unexpected timer"); }, 1, TimeUnit.DAYS);
            requests.close();
            require(timer.isCancelled(), "shutdown must retire dropped retry futures");
        }
    }

    private static void stopDuringLogin() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1);
        CompletableFuture<HttpResult> login = new CompletableFuture<>();
        CompletableFuture<Boolean> running = new CompletableFuture<>();
        AtomicInteger cancelled = new AtomicInteger(), sends = new AtomicInteger(), completions = new AtomicInteger();
        CompletableFuture<Thread> worker = new CompletableFuture<>();
        api.login = () -> {
            worker.complete(Thread.currentThread());
            entered.countDown();
            return login.join(); // Simulate a transport returning a result despite interruption.
        };
        api.globalPost = () -> {
            sends.incrementAndGet();
            return FAILURE;
        };
        try {
            service.sendGlobal("running", ok -> {
                completions.incrementAndGet();
                running.complete(ok);
            });
            await(entered);
            service.sendGlobal("queued", ok -> { if (!ok) cancelled.incrementAndGet(); });
            service.unblockUser("bob", ok -> { if (!ok) cancelled.incrementAndGet(); });
            get(CompletableFuture.runAsync(service::stop));
            service.stop();
            require(cancelled.get() == 2, "shutdown completes each queued action once while login is blocked");
            require(running.isDone() && !get(running), "shutdown releases the action still waiting for login");
            login.complete(Api.LOGIN);
            Thread thread = get(worker);
            thread.join(2_000L);
            require(!thread.isAlive() && completions.get() == 1 && sends.get() == 0,
                    "a late login cannot start a send or complete it twice");
            service.start();
            service.handleEvent("presence", "{\"userId\":\"bob\",\"online\":true}");
            require(service.getCurrentUser() == null && !service.isUserOnline("bob") && !service.isConnected()
                    && "Offline".equals(service.getStatus()), "shutdown is terminal even after delayed login and SSE");
        } finally {
            login.complete(FAILURE);
            service.stop();
        }
    }

    private static void stopDuringAcknowledgement() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1);
        CompletableFuture<HttpResult> response = new CompletableFuture<>();
        CompletableFuture<Boolean> sent = new CompletableFuture<>();
        AtomicInteger posts = new AtomicInteger();
        api.globalPost = () -> {
            posts.incrementAndGet();
            entered.countDown();
            return response.join(); // The transport already has an ACK and ignores interruption.
        };
        try {
            service.sendGlobal("sent", sent::complete);
            await(entered);
            get(CompletableFuture.runAsync(service::stop));
            response.complete(new HttpResult(201, """
                    {"message":{"id":1,"senderId":"me","senderUsername":"Me","text":"sent","createdAt":1}}
                    """));
            require(get(sent) && posts.get() == 1 && service.getGlobalMessages().isEmpty()
                            && "Offline".equals(service.getStatus()), "keep the ACK without reviving a stopped service");
        } finally {
            response.complete(FAILURE);
            service.stop();
        }
    }

    private static void deleteBeforeAcknowledgement() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        String message = """
                {"id":42,"sequence":42,"senderId":"me","senderUsername":"Me","text":"Camp","createdAt":42}
                """;
        api.groupPost = () -> {
            entered.countDown();
            await(release);
            return new HttpResult(201, "{\"message\":" + message + "}");
        };
        try {
            service.handleEvent("group", "{\"action\":\"added\",\"group\":" + GROUP + "}");
            CompletableFuture<Boolean> sent = new CompletableFuture<>();
            service.send(CHAT, "Camp", sent::complete);
            await(entered);
            service.handleEvent("message", "{\"conversationId\":\"" + CHAT + "\",\"message\":" + message + "}");
            require(service.getMessages(CHAT).size() == 1, "SSE echo visible before POST returns");
            service.handleEvent("message_delete", "{\"conversationId\":\"" + CHAT + "\",\"messageId\":42}");
            int version = service.messagesVersion();
            release.countDown();
            require(get(sent) && service.getMessages(CHAT).isEmpty() && service.getGroup(CHAT).lastText().isEmpty()
                    && service.messagesVersion() == version, "ACK must not resurrect a deleted SSE echo or preview");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void renewalBeforePublication() {
        Api api = new Api();
        api.globalPost = () -> OK;
        api.friends = (path, body) -> new HttpResult(401, "{}");
        try (var session = new MessengerSession(api, MessengerConsistencyChecks::account, ignored -> {}, ignored -> {})) {
            require(session.ensure(), "original login");
            var post = session.post("/api/chat/global/messages", "{}");
            require(post.isCurrent(), "response arrived while the original login was active");
            session.request("GET", "/api/chat/friends/requests", null);
            require(session.ensure() && post.result() == OK, "renewal preserves the received acknowledgement");
            require(!post.apply(() -> { throw new AssertionError("late publication"); }),
                    "a login must be checked again at publication time");
        }
    }

    private static void stopDuringStream() throws Exception {
        Api api = new Api();
        CompletableFuture<Thread> reader = new CompletableFuture<>();
        CompletableFuture<Void> resume = new CompletableFuture<>();
        AtomicInteger events = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        String frame = "event: presence\ndata: {}\n\n";
        api.stream = new ByteArrayInputStream(frame.repeat(2).getBytes(StandardCharsets.UTF_8)) {
            @Override public void close() { closes.incrementAndGet(); }
        };
        MessengerSession session = new MessengerSession(api, MessengerConsistencyChecks::account, ignored -> {}, ignored -> {});
        MessengerStream stream = new MessengerStream(session, ignored -> {}, ignored -> {}, (event, data) -> {
            events.incrementAndGet();
            reader.complete(Thread.currentThread());
            resume.join();
            Thread.interrupted(); // A listener can consume the interrupt raised by close().
        });
        try {
            stream.start();
            Thread worker = get(reader);
            stream.close();
            resume.complete(null);
            worker.join(2_000L);
            require(!worker.isAlive() && !stream.isConnected() && events.get() == 1,
                    "close discards buffered events and prevents reconnect after a consumed interrupt");
            require(closes.get() == 1, "shutdown must release the raw stream exactly once, got " + closes);
        } finally {
            resume.complete(null);
            stream.close();
            session.close();
        }
    }

    private static void delayedLoginResponse(int status) throws Exception {
        Api api = new Api();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        api.friends = (path, body) -> {
            entered.countDown();
            await(release);
            return new HttpResult(status, "{}");
        };
        api.globalPost = () -> new HttpResult(401, "{}");
        try (MessengerSession session = new MessengerSession(api, MessengerConsistencyChecks::account, ignored -> {}, ignored -> {})) {
            require(session.ensure(), "establish original login");
            CompletableFuture<HttpResult> late = CompletableFuture.supplyAsync(
                    () -> session.request("GET", "/api/chat/friends/requests", null));
            await(entered);
            require(session.request("POST", "/api/chat/global/messages", "{}").status() == 401
                            && !session.active() && session.ensure(), "renew with identical token text");
            release.countDown();
            require(get(late).status() == (status == 401 ? 401 : 599) && session.active(),
                    "a late response cannot publish stale data or expire the renewed login");
        } finally {
            release.countDown();
        }
    }

    private static void renewedStream() throws Exception {
        Api api = new Api();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), closed = new CountDownLatch(1);
        AtomicInteger events = new AtomicInteger();
        String frame = "event: presence\ndata: {}\n\n";
        api.stream = new ByteArrayInputStream(frame.repeat(2).getBytes(StandardCharsets.UTF_8)) {
            @Override public void close() { closed.countDown(); }
        };
        api.globalPost = () -> new HttpResult(401, "{}");
        try (MessengerSession session = new MessengerSession(api, MessengerConsistencyChecks::account, ignored -> {}, ignored -> {});
             MessengerStream stream = new MessengerStream(session, ignored -> {}, ignored -> {}, (event, data) -> {
                 events.incrementAndGet();
                 entered.countDown();
                 await(release);
             })) {
            stream.start();
            await(entered);
            require(stream.isConnected(), "the original stream is live");
            session.request("POST", "/api/chat/global/messages", "{}");
            require(session.ensure() && !stream.isConnected(), "the old stream cannot represent a new login");
            release.countDown();
            await(closed);
            require(events.get() == 1 && session.active(), "buffered events are discarded after login changes");
        } finally {
            release.countDown();
        }
    }

    private static void readRecovery() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        try {
            service.selectConversation(CHAT);
            drain(service);
            service.selectConversation(CHAT);
            drain(service);
            service.selectConversation(CHAT);
            drain(service);
            require(api.reads.equals(List.of("{\"sequence\":4}", "{\"sequence\":4}")), "503 retries on reopen, 200 suppresses duplicates");
        } finally {
            service.stop();
        }
    }

    private static void directConversationOwnership() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        try {
            CompletableFuture<String> opened = new CompletableFuture<>();
            service.openConversation("bob", opened::complete);
            require(CHAT.equals(get(opened)), "a resolved conversation is returned to the caller");
            drain(service);
            require(service.getSelectedConversation() == null && service.getDirectUnread() == 2 && api.reads.isEmpty(),
                    "a background response cannot select the chat or mark it read");
            CompletableFuture<String> mismatched = new CompletableFuture<>();
            service.openConversation("other", mismatched::complete);
            require(get(mismatched) == null, "a conversation for a different participant is rejected");
            api.direct = OK;
            CompletableFuture<String> malformed = new CompletableFuture<>();
            service.openConversation("bob", malformed::complete);
            require(get(malformed) == null, "a malformed open response still completes the callback");
        } finally {
            service.stop();
        }
        CompletableFuture<String> stopped = new CompletableFuture<>();
        service.openConversation("bob", stopped::complete);
        require(get(stopped) == null, "an open rejected during shutdown releases its callback");
    }

    private static void directConversationRemoval() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        String removed = """
                {"action":"removed","user":{"id":"bob","username":"Bob"},"online":false}
                """;
        String echo = """
                {"conversationId":"%s","message":{"id":5,"sequence":5,"senderId":"bob","senderUsername":"Bob",
                "text":"Point","createdAt":5,"attachment":{"type":"waypoint","serverKey":"%s",
                "dimension":"minecraft:overworld","x":2,"y":64,"z":3}}}
                """.formatted(CHAT, "a".repeat(64));
        try {
            var opened = new CompletableFuture<String>();
            service.openConversation("bob", opened::complete);
            require(CHAT.equals(get(opened)), "initial chat");
            service.selectConversation(CHAT);
            drain(service);
            service.handleEvent("message", echo);
            drain(service);
            require(service.sharedPoints().size() == 1, "point in direct history");
            HttpResult retained = api.directs;
            for (HttpResult response : List.of(retained, FAILURE, OK)) {
                api.directs = response;
                service.handleEvent("friend", removed);
                drain(service);
                require(service.sharedPoints().size() == 1 && service.getConversations().size() == 1
                        && CHAT.equals(service.getSelectedConversation()),
                        "block, failed or malformed list must not erase a retained conversation");
            }
            api.directs = new HttpResult(200, "{\"conversations\":[]}");
            service.handleEvent("friend", removed);
            drain(service);
            require(service.getSelectedConversation() == null && service.getConversations().isEmpty()
                    && service.sharedPoints().isEmpty() && service.getMessages(CHAT).isEmpty(),
                    "confirmed remote removal clears selection, messages and points");
            service.handleEvent("message", echo);
            service.selectConversation(CHAT);
            var sent = new CompletableFuture<Boolean>();
            api.groupPost = () -> { throw new AssertionError("POST after removal"); };
            service.send(CHAT, "late", sent::complete);
            require(!get(sent) && service.getSelectedConversation() == null && service.getMessages(CHAT).isEmpty(),
                    "late echo and queued UI actions cannot restore removed history");
            api.directs = retained;
            var reopened = new CompletableFuture<String>();
            service.openConversation("bob", reopened::complete);
            require(CHAT.equals(get(reopened)), "confirmed membership can restore a conversation id");
            service.handleEvent("message", echo);
            require(service.sharedPoints().size() == 1, "confirmed conversation accepts new events");
            service.handleEvent("ping", "{}");
            require(service.getActivePings().isEmpty(), "heartbeat is not a waypoint");
        } finally {
            service.stop();
        }
    }

    private static void privacyWrites() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            api.privacy.add(() -> SHARING);
            CompletableFuture<Boolean> initial = new CompletableFuture<>();
            service.setShareServer(true, initial::complete);
            require(get(initial) && service.isSharingServer(), "initial server sharing confirmed");
            api.privacy.add(() -> {
                entered.countDown();
                await(release);
                return FAILURE;
            });
            api.privacy.add(() -> FAILURE);
            CompletableFuture<Boolean> first = new CompletableFuture<>(), second = new CompletableFuture<>();
            service.setShareServer(false, first::complete);
            await(entered);
            service.setShareServer(true, second::complete);
            release.countDown();
            require(!get(first) && !get(second) && service.isSharingServer(), "two failed writes restore the confirmed value");
            drain(service);
            require(api.snapshotReads.get() == 1, "only the latest uncertain privacy write reconciles");
            api.privacy.add(() -> OK);
            CompletableFuture<Boolean> malformed = new CompletableFuture<>();
            service.setShareServer(false, malformed::complete);
            require(!get(malformed) && service.isSharingServer(), "empty 200 does not confirm a privacy change");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private enum GroupRemoval { BEFORE_ACK, AFTER_ACK, REJOIN_BEFORE_ACK }

    private static void removedGroupAcknowledgement(GroupRemoval order) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger posts = new AtomicInteger();
        String joined = """
                {"action":"added","group":%s}
                """.formatted(GROUP);
        String removed = """
                {"action":"removed","groupId":"%s"}
                """.formatted(CHAT);
        String attachment = """
                {"type":"waypoint","serverKey":"%s","dimension":"minecraft:overworld","x":1,"y":64,"z":2}
                """.formatted("a".repeat(64));
        api.groupPost = () -> {
            posts.incrementAndGet();
            entered.countDown();
            await(release);
            return new HttpResult(201, """
                    {"message":{"id":42,"sequence":42,"senderId":"me","senderUsername":"Me","text":"Camp",
                                "createdAt":42,"attachment":%s}}
                    """.formatted(attachment));
        };
        try {
            service.handleEvent("group", joined);
            require(service.getGroup(CHAT) != null, "the group is present when sending starts");
            CompletableFuture<Boolean> sent = new CompletableFuture<>(), queued = new CompletableFuture<>();
            service.sendWithAttachment(CHAT, "Camp", JsonParser.parseString(attachment).getAsJsonObject(), sent::complete);
            await(entered);
            if (order != GroupRemoval.AFTER_ACK) {
                service.send(CHAT, "queued", queued::complete);
                service.handleEvent("group", removed);
                if (order == GroupRemoval.REJOIN_BEFORE_ACK) service.handleEvent("group", joined);
            }
            release.countDown();
            require(get(sent), "an accepted send must still complete successfully after removal");
            if (order == GroupRemoval.AFTER_ACK) {
                require(service.getMessages(CHAT).size() == 1 && service.sharedPoints().size() == 1,
                        "a current acknowledgement publishes the message and its waypoint");
                service.handleEvent("group", removed);
            } else {
                require(!get(queued) && posts.get() == 1, "a queued send cannot cross a membership change");
            }
            drain(service);
            require(service.getMessages(CHAT).isEmpty() && service.sharedPoints().isEmpty() && api.groupReads.get() == 0,
                    "an old acknowledgement cannot restore history, waypoints or trigger a group reload: " + order);
            Group group = service.getGroup(CHAT);
            if (order == GroupRemoval.REJOIN_BEFORE_ACK) {
                require(group != null && group.lastText().isEmpty(), "a rejoined group keeps its new preview");
                CompletableFuture<Boolean> current = new CompletableFuture<>();
                service.send(CHAT, "Camp", current::complete);
                require(get(current) && posts.get() == 2 && service.getMessages(CHAT).size() == 1,
                        "sends from the new membership still work");
            } else require(group == null, "the removed group must stay absent");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void pointWritesAcrossRejoin() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger deletes = new AtomicInteger();
        String joined = "{\"action\":\"added\",\"group\":" + GROUP + "}";
        String point = """
                {"type":"waypoint","serverKey":"%s","dimension":"minecraft:overworld","x":1,"y":64,"z":2}
                """.formatted("a".repeat(64));
        var attachment = JsonParser.parseString(point).getAsJsonObject();
        String message = """
                {"id":42,"sequence":42,"senderId":"me","senderUsername":"Me","text":"%s","createdAt":42,"attachment":%s}
                """;
        String restored = "{\"conversationId\":\"" + CHAT + "\",\"message\":" + message.formatted("Current", point) + "}";
        api.editPoint = body -> {
            String text = JsonParser.parseString(body).getAsJsonObject().get("text").getAsString();
            entered.countDown();
            await(release);
            return new HttpResult(200, "{\"message\":" + message.formatted(text, point) + "}");
        };
        api.deletePoint = () -> {
            deletes.incrementAndGet();
            return OK;
        };
        try {
            service.handleEvent("group", joined);
            service.handleEvent("message", restored);
            CompletableFuture<Boolean> edit = new CompletableFuture<>(), delete = new CompletableFuture<>();
            service.editPoint(CHAT, 42, "Old", attachment, edit::complete);
            await(entered);
            service.deletePoint(CHAT, 42, delete::complete);
            service.handleEvent("group", "{\"action\":\"removed\",\"groupId\":\"" + CHAT + "\"}");
            service.handleEvent("group", joined);
            service.handleEvent("message", restored);
            release.countDown();
            require(get(edit) && !get(delete) && deletes.get() == 0, "only the edit had reached the server before leaving");
            require(service.getGroup(CHAT).lastText().equals("Current")
                    && service.sharedPoints().getFirst().message().text().equals("Current"), "old edit overwrote rejoined group");

            CompletableFuture<Boolean> changed = new CompletableFuture<>(), removed = new CompletableFuture<>();
            service.editPoint(CHAT, 42, " New ", attachment, changed::complete);
            require(get(changed) && service.getGroup(CHAT).lastText().equals("New")
                    && service.sharedPoints().getFirst().message().text().equals("New"), "current edit updates point and preview");
            service.deletePoint(CHAT, 42, removed::complete);
            require(get(removed) && deletes.get() == 1 && service.getGroup(CHAT).lastText().isEmpty()
                    && service.sharedPoints().isEmpty(), "current delete clears point and preview");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void groupFailures() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        AtomicInteger callbacks = new AtomicInteger();
        try {
            rejectGroup(service, "{}", "group.id");
            rejectGroup(service, "{\"id\":\"abc\",\"name\":null}", "group.name");
            rejectGroup(service, "{\"id\":\"abc\",\"name\":\"Test\",\"ownerId\":\" \"}", "group.ownerId");
            rejectGroup(service, GROUP.replace("[]", "[{}]"), "group.members[].id");
            var row = JsonParser.parseString(GROUP).getAsJsonObject();
            row.add("lastMessage", JsonParser.parseString("{\"text\":\"\",\"createdAt\":42}"));
            Group parsed = service.groupOf(row, true, null);
            require(parsed.lastSender() == null && parsed.lastCreatedAt() == 42, "sender name may be omitted");
            service.handleEvent("group_invite", "{\"invite\":" + INVITE + "}");
            CompletableFuture<String> accept = new CompletableFuture<>();
            service.acceptGroupInvite(4L, accept::complete);
            require(get(accept) == null && service.getGroupInvites().size() == 1, "a failed accept preserves the invitation");
            CompletableFuture<Boolean> decline = new CompletableFuture<>();
            service.declineGroupInvite(4L, decline::complete);
            require(!get(decline) && service.getGroupInvites().size() == 1, "a lost decline response keeps a retryable invite");
            CompletableFuture<String> create = new CompletableFuture<>();
            service.createGroup("Squad", List.of(), id -> {
                callbacks.incrementAndGet();
                create.complete(id);
            });
            require(get(create) == null, "invalid group data completes the form with an error");
            drain(service);
            require(callbacks.get() == 1 && api.creates.get() == 1 && api.groupReads.get() == 3,
                    "ambiguous operations reconcile without a second POST or duplicate callback");
        } finally {
            service.stop();
        }
        service.createGroup("Squad", List.of(), id -> callbacks.incrementAndGet());
        require(callbacks.get() == 2, "a rejected group operation completes synchronously");
    }

    private static void rejectGroup(MessengerService service, String json, String field) {
        try {
            service.groupOf(JsonParser.parseString(json), false, null);
            throw new AssertionError("Invalid " + field + " accepted");
        } catch (IllegalStateException malformed) {
            require(malformed.getMessage().contains(field), "missing field name for " + field);
        }
    }

    private static void pointPreviews(boolean newerSnapshot) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        String point = """
                {"id":%d,"sequence":%d,"senderId":"me","senderUsername":"Me","text":"%s","createdAt":%d,
                 "attachment":{"type":"waypoint","serverKey":"%s","dimension":"minecraft:overworld","x":1,"y":64,"z":2}}
                """;
        String key = "a".repeat(64);
        String older = """
                {"id":7,"sequence":7,"senderId":"bob","senderUsername":"Bob","text":"previous","createdAt":7}
                """;
        String direct = point.formatted(8, 8, "Camp", 8, key), group = point.formatted(9, 9, "Base", 9, key);
        String newer = """
                {"id":10,"sequence":10,"senderId":"bob","senderUsername":"Bob","text":"newer","createdAt":10}
                """;
        String snapshot = """
                {"friends":[],"blocked":[],"blockedBy":[],"requests":[],"groupInvites":[],
                 "conversations":[{"id":"direct","participant":{"id":"bob","username":"Bob"},"lastMessage":%s,"unreadCount":%d}],
                 "groups":[{"id":"%s","name":"Squad","ownerId":"me","members":[],"lastMessage":%s}],
                 "global":{"messages":[]},"messages":{"direct":[%s],"%s":[%s,%s]}}
                """;
        HttpResult initial = new HttpResult(200, snapshot.formatted(direct, 0, CHAT, group, direct, CHAT, older, group));
        try {
            drain(service);
            api.snapshot = () -> initial;
            require(service.bootstrap() && service.sharedPoints().size() == 2, "both point cards are loaded");
            api.snapshot = () -> {
                entered.countDown();
                await(release);
                return newerSnapshot ? new HttpResult(200, snapshot.formatted(newer, 1, CHAT, group,
                        direct + "," + newer, CHAT, older, group)) : initial;
            };
            CompletableFuture<Boolean> pending = CompletableFuture.supplyAsync(service::bootstrap);
            await(entered);
            service.handleEvent("message_update", """
                    {"conversationId":"direct","message":%s}
                    """.formatted(point.formatted(8, 8, "Lake", 8, key)));
            service.handleEvent("message_delete", "{\"conversationId\":\"" + CHAT + "\",\"messageId\":9}");
            require(service.getMessages("direct").getLast().text().equals("Lake") && service.getMessages(CHAT).size() == 1,
                    "live events update both histories before the snapshot arrives");
            require(service.getConversations().getFirst().lastText().equals("Lake")
                            && service.getGroup(CHAT).lastText().equals("previous"),
                    "editing and deleting the latest points must immediately update both chat previews");
            release.countDown();
            require(get(pending), "delayed point snapshot succeeds");
            Group preview = service.getGroup(CHAT);
            var conversation = service.getConversations().getFirst();
            require(conversation.lastText().equals(newerSnapshot ? "newer" : "Lake")
                            && conversation.unreadCount() == (newerSnapshot ? 1 : 0) && preview.unreadCount() == 0
                            && preview.lastText().equals("previous") && preview.lastSender().equals("Bob")
                            && preview.lastCreatedAt() == 7 && service.sharedPoints().size() == 1,
                    "a delayed snapshot cannot restore stale point previews or the deleted waypoint");
            service.handleEvent("message_delete", "{\"conversationId\":\"direct\",\"messageId\":8}");
            var remaining = service.getConversations().getFirst();
            require(service.sharedPoints().isEmpty(), "all deleted waypoints leave the shared list");
            if (newerSnapshot) {
                require(remaining == conversation, "deleting an older point leaves the newer preview untouched");
            } else {
                require(remaining.lastText().isEmpty() && remaining.lastCreatedAt() == 0,
                        "deleting the only message must clear its preview");
            }
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void deleteBeforeHistory(boolean paged) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        String previous = """
                {"id":7,"senderId":"bob","senderUsername":"Bob","text":"previous","createdAt":7}
                """;
        String deleted = """
                {"id":9,"senderId":"me","senderUsername":"Me","text":"deleted","createdAt":9}
                """;
        String rows = "[" + previous + "," + deleted + "]";
        String snapshot = """
                {"friends":[],"blocked":[],"blockedBy":[],"requests":[],"groupInvites":[],"conversations":[],
                 "groups":[{"id":"%s","name":"Squad","ownerId":"me","members":[],"lastMessage":%s,"unreadCount":1}],%s}
                """.formatted(CHAT, deleted, paged ? "\"historyIds\":[\"" + CHAT + "\"]"
                : "\"global\":{\"messages\":[]},\"messages\":{\"" + CHAT + "\":" + rows + "}");
        Runnable remove = () -> service.handleEvent("message_delete", "{\"conversationId\":\"" + CHAT + "\",\"messageId\":9}");
        try {
            drain(service);
            api.snapshot = () -> {
                if (!paged) remove.run();
                return new HttpResult(200, snapshot);
            };
            api.history = path -> {
                if (!path.contains(CHAT)) return new HttpResult(200, "{\"messages\":[]}");
                remove.run();
                return new HttpResult(200, "{\"messages\":" + rows + "}");
            };
            require(service.bootstrap() && service.getMessages(CHAT).size() == 1
                            && service.getMessages(CHAT).getLast().id() == 7,
                    "the first history response must exclude the deleted message");
            var group = service.getGroup(CHAT);
            require(group.lastText().equals("previous") && "Bob".equals(group.lastSender())
                            && group.lastCreatedAt() == 7 && group.unreadCount() == 1,
                    "deletion before the first " + (paged ? "paged" : "inline") + " history keeps the surviving preview");
        } finally {
            service.stop();
        }
    }

    private static void delayedSnapshot(boolean alreadyCounted) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        String pushed = """
                {"id":9,"sequence":9,"senderId":"bob","senderUsername":"Bob","text":"fresh","createdAt":9}
                """;
        String older = """
                {"id":8,"sequence":8,"senderId":"bob","senderUsername":"Bob","text":"old","createdAt":8}
                """;
        String snapshot = """
                {"friends":[{"id":"bob","username":"Bob","online":false}],"blocked":[],"blockedBy":[],"requests":[],
                 "groups":[%s],"groupInvites":[%s],"conversations":[{"id":"direct","participant":{"id":"bob","username":"Bob"},
                 "lastMessage":%s,"unreadCount":%d}],"global":{"messages":[]},"messages":{"direct":[%s],"%s":[%s]}}
                """;
        try {
            drain(service);
            api.snapshot = () -> new HttpResult(200, snapshot.formatted(GROUP, INVITE, older, 2, older, CHAT, older));
            require(service.bootstrap() && service.getGroup(CHAT) != null && service.getMessages(CHAT).size() == 1,
                    "initial snapshot includes group and history");
            AtomicInteger notices = new AtomicInteger();
            service.setNoticeListener(ignored -> notices.incrementAndGet());
            api.snapshot = () -> {
                entered.countDown();
                await(release);
                return new HttpResult(200, snapshot.formatted(GROUP, INVITE, alreadyCounted ? pushed : older,
                        alreadyCounted ? 3 : 2, alreadyCounted ? older + "," + pushed : older, CHAT, older));
            };
            CompletableFuture<Boolean> pending = CompletableFuture.supplyAsync(service::bootstrap);
            await(entered);
            service.handleEvent("group", "{\"action\":\"removed\",\"groupId\":\"" + CHAT + "\"}");
            service.handleEvent("group_invite", "{\"removedId\":4}");
            service.handleEvent("presence", """
                    {"userId":"bob","online":true,"server":{"name":"Hub","address":"example.net"}}
                    """);
            String event = "{\"conversationId\":\"direct\",\"message\":" + pushed + "}";
            service.handleEvent("message", event);
            service.handleEvent("message", event);
            require(service.getDirectUnread() == 3 && service.getGroup(CHAT) == null,
                    "stream changes are visible while HTTP is still pending");
            release.countDown();
            require(get(pending), "delayed snapshot succeeds");
            require(service.getGroup(CHAT) == null && service.getMessages(CHAT).isEmpty() && service.getGroupInvites().isEmpty(),
                    "an old response cannot resurrect a removed group, its history or a removed invitation");
            require(service.getDirectUnread() == 3 && service.getMessages("direct").size() == 2
                            && service.getConversations().getFirst().lastText().equals("fresh"),
                    "the preview, history and unread count agree whether the HTTP snapshot contains the SSE event or not");
            require(service.isUserOnline("bob") && service.getServer("bob").address().equals("example.net")
                            && notices.get() == 2, "presence and server survive, replay does not duplicate notifications");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void outgoingFriendRequests() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger posts = new AtomicInteger(), logins = new AtomicInteger();
        List<String> calls = new ArrayList<>();
        api.login = () -> {
            logins.incrementAndGet();
            return Api.LOGIN;
        };
        api.friends = (route, body) -> {
            calls.add(route);
            return switch (route) {
                case "GET /api/chat/users/lookup?username=B%2Bb" -> new HttpResult(200, "{\"user\":{\"id\":\"bob\"}}");
                case "POST /api/chat/friends/requests" -> {
                    require("bob".equals(JsonParser.parseString(body).getAsJsonObject().get("targetUserId").getAsString()),
                            "send uses the resolved user id");
                    int attempt = posts.incrementAndGet();
                    if (attempt == 1) {
                        entered.countDown();
                        await(release);
                        yield new HttpResult(401, "{}");
                    }
                    if (attempt == 3) yield FAILURE;
                    yield new HttpResult(201, "{\"status\":\"pending\"}");
                }
                case "GET /api/chat/friends/requests" -> new HttpResult(200, """
                        {"requests":[],"outgoing":[{"id":7,"status":"pending","createdAt":1,
                         "requester":{"id":"me","username":"Me"},"target":{"id":"bob","username":"B+b"}}]}
                        """);
                case "POST /api/chat/friends/cancel" -> "{\"requestId\":7}".equals(body) ? OK : FAILURE;
                default -> throw new AssertionError(route);
            };
        };
        try {
            CompletableFuture<Boolean> self = new CompletableFuture<>();
            service.sendFriendRequest("me", self::complete);
            require(!get(self) && MessengerService.FRIEND_REQUEST_SELF.equals(service.getStatus()) && calls.isEmpty(),
                    "cannot send a request to the current user");
            CompletableFuture<Boolean> sent = new CompletableFuture<>(), duplicate = new CompletableFuture<>();
            service.sendFriendRequest("bob", sent::complete);
            await(entered);
            service.sendFriendRequest("bob", duplicate::complete);
            require(Boolean.FALSE.equals(duplicate.getNow(null)), "an in-flight duplicate fails immediately");
            release.countDown();
            require(get(sent) && posts.get() == 2 && logins.get() == 2 && service.hasSentFriendRequest("bob"),
                    "an expired session is renewed once before retrying the send");
            CompletableFuture<Boolean> lookup = new CompletableFuture<>();
            service.addFriendByUsername("  B+b  ", lookup::complete);
            require(get(lookup) && service.getOutgoingRequests().getFirst().id() == 7 && calls.equals(List.of(
                    "POST /api/chat/friends/requests", "POST /api/chat/friends/requests",
                    "GET /api/chat/users/lookup?username=B%2Bb", "GET /api/chat/friends/requests")),
                    "lookup refreshes the pending request without resending it");
            CompletableFuture<Boolean> cancelled = new CompletableFuture<>();
            service.cancelFriendRequest(7L, cancelled::complete);
            require(get(cancelled) && !service.hasSentFriendRequest("bob") && service.getOutgoingRequests().isEmpty(),
                    "cancellation clears both the local send and the server row");
            CompletableFuture<Boolean> retryable = new CompletableFuture<>(), again = new CompletableFuture<>();
            service.sendFriendRequest("bob", success -> {
                retryable.complete(!success && !service.hasSentFriendRequest("bob"));
                service.sendFriendRequest("bob", again::complete);
            });
            require(get(retryable) && get(again) && posts.get() == 4,
                    "a cancelled request can be sent again and a failed send unlocks retries before completion");
            service.handleEvent("friend", """
                    {"action":"added","user":{"id":"bob","username":"B+b"},"online":true}
                    """);
            require(service.isFriend("bob") && !service.hasSentFriendRequest("bob"),
                    "the friend event also clears a send that has no outgoing row yet");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void declinedBeforeOutgoing(boolean beforeAck) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger posts = new AtomicInteger(), reads = new AtomicInteger();
        api.friends = (route, body) -> switch (route) {
            case "POST /api/chat/friends/requests" -> {
                posts.incrementAndGet();
                entered.countDown();
                await(release);
                yield new HttpResult(201, "{\"status\":\"pending\"}");
            }
            case "GET /api/chat/friends/requests" -> {
                if (reads.incrementAndGet() > 1) yield FAILURE;
                yield new HttpResult(200, """
                        {"requests":[],"outgoing":[{"id":8,"status":"pending","createdAt":1,
                         "requester":{"id":"me","username":"Me"},"target":{"id":"alice","username":"Alice"}}]}
                        """);
            }
            default -> throw new AssertionError(route);
        };
        try {
            CompletableFuture<Boolean> first = new CompletableFuture<>();
            service.sendFriendRequest("bob", first::complete);
            await(entered);
            if (!beforeAck) {
                release.countDown();
                require(get(first) && service.hasSentFriendRequest("bob"), "the unlisted send is pending");
            }
            require(service.getOutgoingRequests().isEmpty(), "the server has not yet supplied a request id");
            service.handleEvent("friend_request", "{\"removedId\":7}");
            release.countDown();
            require(get(first), "the server accepted the original send");
            drain(service);
            require(reads.get() == 1 && !service.hasSentFriendRequest("bob") && service.hasSentFriendRequest("alice"),
                    "a decline before the first list reconciles only the missing target, beforeAck=" + beforeAck);
            CompletableFuture<Boolean> retry = new CompletableFuture<>();
            service.sendFriendRequest("bob", retry::complete);
            require(get(retry) && posts.get() == 2 && service.hasSentFriendRequest("bob"),
                    "the next send must reach the server after a decline");
            service.refreshRequestsAsync();
            drain(service);
            require(reads.get() == 2 && service.hasSentFriendRequest("bob") && service.hasSentFriendRequest("alice"),
                    "a failed refresh preserves listed and unlisted sends");
            String snapshot = """
                    {"friends":[],"requests":[],%s"blocked":[],"blockedBy":[],"groups":[],"groupInvites":[],
                     "conversations":[],"global":{"messages":[]},"messages":{}}
                    """;
            api.snapshot = () -> new HttpResult(200, snapshot.formatted(""));
            require(service.bootstrap() && service.hasSentFriendRequest("bob") && service.hasSentFriendRequest("alice")
                            && service.getOutgoingRequests().getFirst().id() == 8,
                    "a full snapshot without outgoing preserves listed and unlisted sends");
            api.snapshot = () -> new HttpResult(200, snapshot.formatted("\"outgoing\":[],"));
            require(service.bootstrap() && !service.hasSentFriendRequest("bob") && !service.hasSentFriendRequest("alice")
                            && service.getOutgoingRequests().isEmpty(),
                    "an explicit empty outgoing list supersedes both pending sends");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void incomingFriendRequests() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger(), accepts = new AtomicInteger(), declines = new AtomicInteger();
        api.friends = (route, body) -> switch (route) {
            case "GET /api/chat/friends/requests" -> {
                reads.incrementAndGet();
                entered.countDown();
                await(release);
                yield new HttpResult(200, "{\"requests\":[],\"outgoing\":[]}");
            }
            case "POST /api/chat/friends/accept" -> {
                accepts.incrementAndGet();
                yield "{\"requestId\":8}".equals(body) ? new HttpResult(200, """
                        {"friend":{"id":"bob","username":"B+b","online":true}}
                        """) : FAILURE;
            }
            case "POST /api/chat/friends/decline" ->
                    "{\"requestId\":9}".equals(body) && declines.incrementAndGet() == 2 ? OK : FAILURE;
            default -> throw new AssertionError(route);
        };
        String push = """
                {"request":{"id":8,"status":"pending","createdAt":1,
                 "requester":{"id":"bob","username":"B+b"},"target":{"id":"me","username":"Me"}}}
                """;
        try {
            List<Notice> notices = new ArrayList<>();
            service.setNoticeListener(notices::add);
            service.refreshRequestsAsync();
            await(entered);
            service.refreshRequestsAsync();
            service.handleEvent("friend_request", push);
            require(notices.size() == 1 && notices.getFirst().kind() == NoticeKind.FRIEND_REQUEST
                    && service.getRequests().size() == 1, "a pushed request is visible during refresh");
            release.countDown();
            drain(service);
            require(reads.get() == 1 && service.getRequests().getFirst().id() == 8,
                    "concurrent refreshes coalesce and the older response keeps the incoming event");
            CompletableFuture<Boolean> accepted = new CompletableFuture<>();
            service.sendFriendRequest("bob", accepted::complete);
            require(get(accepted) && accepts.get() == 1 && service.getRequests().isEmpty()
                    && service.isFriend("bob") && service.isUserOnline("bob"),
                    "a reciprocal request accepts the existing invitation and publishes presence before completion");
            service.handleEvent("friend_request", """
                    {"request":{"id":9,"status":"pending","createdAt":2,
                     "requester":{"id":"alice","username":"Alice"},"target":{"id":"me","username":"Me"}}}
                    """);
            CompletableFuture<Boolean> failed = new CompletableFuture<>(), declined = new CompletableFuture<>();
            service.declineFriendRequest(9L, failed::complete);
            require(!get(failed) && service.getRequests().getFirst().id() == 9,
                    "a failed decline keeps the invitation available for retry");
            service.declineFriendRequest(9L, declined::complete);
            require(get(declined) && service.getRequests().isEmpty() && declines.get() == 2,
                    "only a successful decline removes the invitation");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void friendOrder() {
        ChatRoster roster = new ChatRoster();
        var alice = new Friend("alice", "Alice", 1);
        var bob = new Friend("bob", "Bob", 2);
        var carol = new Friend("carol", "Carol", 3);
        roster.addFriend(bob, true);
        roster.addFriend(alice, false);
        roster.addFriend(carol, true);
        var ordered = roster.friendsOnlineFirst("me", true);
        require(ordered.equals(List.of(bob, carol, alice)) && ordered == roster.friendsOnlineFirst("me", true),
                "stable friend partition reuses its snapshot between frames");
        roster.setPresence("alice", true, null);
        require(roster.friendsOnlineFirst("me", true).equals(List.of(alice, bob, carol))
                        && ordered.equals(List.of(bob, carol, alice)), "presence changes preserve the previously drawn rows");
        roster.removeFriend("bob");
        require(roster.friendsOnlineFirst("me", true).equals(List.of(alice, carol)), "a removal invalidates friend order");
        try (var snapshot = roster.beginRefresh(true)) {
            snapshot.friends(List.of(bob, alice));
            roster.setPresence("alice", true, null);
            snapshot.commit();
        }
        require(roster.friendsOnlineFirst("me", true).equals(List.of(alice, bob)),
                "a published snapshot orders friends using the replayed presence");
    }

    private static void malformedBootstrap() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        try {
            drain(service);
            String profile = """
                    {"friends":[{"id":"bob","username":"Bob","online":true}],"requests":[],"blocked":[],"blockedBy":[],
                     "conversations":[],"groups":[],"groupInvites":[],"privacy":{"shareServer":true},%s}
                    """;
            api.snapshot = () -> new HttpResult(200, profile.formatted("""
                    "messages":{"chat":[{"id":1,"senderId":"bob","senderUsername":"Bob","text":"fresh","createdAt":1}]},
                    "global":{"messages":[{"id":2}]}
                    """));
            require(!service.bootstrap() && service.getMessages("chat").isEmpty() && service.getFriends().isEmpty()
                            && !service.isSharingServer(), "a broken global message cannot publish earlier direct history");
            api.snapshot = () -> new HttpResult(200, profile.formatted("\"historyIds\":null"));
            require(!service.bootstrap() && service.getGlobalMessages().isEmpty() && service.getFriends().isEmpty()
                            && !service.isSharingServer(), "bad history ids leave roster, global history and privacy untouched");
            api.snapshot = () -> new HttpResult(200, profile.formatted("\"historyIds\":[\"chat\"]"));
            require(service.bootstrap() && service.getMessages("chat").size() == 1 && service.getFriends().size() == 1
                            && service.isSharingServer(), "valid paged data can follow a rejected bootstrap");
        } finally {
            service.stop();
        }
    }

    private static HttpResult firstPage() {
        return fullPage(21);
    }

    private static HttpResult fullPage(int first) {
        List<String> data = new ArrayList<>();
        for (int i = first; i < first + 20; i++) {
            data.add("""
                    {"id":%d,"sequence":%d,"senderId":"bob","senderUsername":"Bob","text":"initial","createdAt":1}
                    """.formatted(i, i));
        }
        return new HttpResult(200, "{\"messages\":[" + String.join(",", data) + "]}");
    }

    private static void pagePriority() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        String global = MessengerService.GLOBAL_CONVERSATION_ID;
        List<String> order = new ArrayList<>();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), last = new CountDownLatch(1);
        try {
            api.history = path -> {
                if (path.contains(CHAT)) {
                    order.add("selected");
                } else if (path.endsWith("&before=21")) {
                    order.add("continue");
                    last.countDown();
                } else {
                    order.add("first");
                    entered.countDown();
                    await(release);
                    return firstPage();
                }
                return new HttpResult(200, "{\"messages\":[]}");
            };
            api.globalPost = () -> {
                order.add("send");
                return new HttpResult(201, """
                        {"message":{"id":41,"senderId":"me","senderUsername":"Me","text":"sent","createdAt":1}}
                        """);
            };
            service.selectConversation(global);
            await(entered);
            service.selectConversation(CHAT);
            service.selectConversation(CHAT);
            CompletableFuture<Boolean> sent = new CompletableFuture<>();
            service.sendGlobal("sent", sent::complete);
            service.handleEvent("message_update", """
                    {"conversationId":"%s","message":{"id":21,"senderId":"bob","senderUsername":"Bob","text":"edited","createdAt":1}}
                    """.formatted(global));
            service.handleEvent("message_delete", "{\"conversationId\":\"" + global + "\",\"messageId\":22}");
            release.countDown();
            require(get(sent), "priority send must complete");
            await(last);
            api.globalPost = () -> FAILURE;
            drain(service);
            require(order.equals(List.of("first", "send", "selected", "continue")), "unexpected HTTP order " + order);
            var rows = service.getGlobalMessages();
            require(rows.size() == 20 && rows.getFirst().text().equals("edited") && rows.getLast().id() == 41
                            && rows.stream().noneMatch(message -> message.id() == 22),
                    "edits, deletions and the priority send survive pagination");
        } finally {
            release.countDown();
            service.stop();
        }
    }

    private static void retryHistory(boolean expire) throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        AtomicInteger requests = new AtomicInteger();
        try {
            drain(service);
            api.snapshot = () -> new HttpResult(200, """
                    {"friends":[],"requests":[],"blocked":[],"blockedBy":[],"conversations":[],"groups":[],
                     "groupInvites":[],"privacy":{"shareServer":false},"historyIds":[]}
                    """);
            api.history = path -> switch (requests.incrementAndGet()) {
                case 1, 3 -> firstPage();
                case 2 -> expire ? new HttpResult(401, "{}") : FAILURE;
                default -> new HttpResult(200, "{\"messages\":[]}");
            };
            require(!service.bootstrap() && service.getGlobalMessages().isEmpty(), "failed page cannot publish partial history");
            drain(service);
            require(service.bootstrap() && service.getGlobalMessages().size() == 20 && requests.get() == 4,
                    "the next successful session can retry history");
        } finally {
            service.stop();
        }
    }

    private static void malformedHistory() throws Exception {
        Api api = new Api();
        MessengerService service = service(api);
        try {
            drain(service);
            api.snapshot = () -> new HttpResult(200, """
                    {"friends":[],"requests":[],"blocked":[],"blockedBy":[],"conversations":[],"groups":[],
                     "groupInvites":[],"historyIds":[]}
                    """);
            require(service.bootstrap(), "seed a valid history before a broken refresh");
            var saved = service.getGlobalMessages();
            api.history = path -> firstPage();
            require(!service.bootstrap() && service.getGlobalMessages().equals(saved),
                    "a repeated full page cannot replace history with a partial result");
            api.history = path -> path.contains("before=") ? new HttpResult(200, """
                    {"messages":[{"id":21,"senderId":"bob","senderUsername":"Bob","text":"duplicate","createdAt":1}]}
                    """) : firstPage();
            require(!service.bootstrap() && service.getGlobalMessages().equals(saved),
                    "a short page repeating the cursor is not a valid end of history");
            api.history = path -> path.contains("before=") ? new HttpResult(200, "{\"messages\":[{}]}") : firstPage();
            require(!service.bootstrap() && service.getGlobalMessages().equals(saved),
                    "an item without an id cannot truncate a previously valid history");
            for (String id : List.of("[1]", "null", "0", "1.5", "9223372036854775808")) {
                api.history = path -> path.contains("before=") ? new HttpResult(200, """
                        {"messages":[{"id":%s,"senderId":"bob","senderUsername":"Bob","text":"invalid","createdAt":1}]}
                        """.formatted(id)) : firstPage();
                require(!service.bootstrap() && service.getGlobalMessages().equals(saved),
                        "an invalid message id must preserve the previous history: " + id);
            }
            api.history = path -> path.endsWith("before=21") ? fullPage(2)
                    : path.endsWith("before=2") ? new HttpResult(200, "{\"messages\":[]}") : firstPage();
            require(service.bootstrap() && service.getGlobalMessages().size() == 39
                            && service.getGlobalMessages().getFirst().id() == 2L,
                    "overlapping pages are deduplicated when the cursor advances");
        } finally {
            service.stop();
        }
    }

    private static void partialSnapshots() {
        ChatRoster roster = new ChatRoster();
        var friend = new Friend("bob", "Bob", 1);
        roster.addFriend(friend, false);
        try (var snapshot = roster.beginRefresh(false)) {
            roster.removeFriend("bob");
            roster.setBlockedBy("alice", true);
            snapshot.friends(List.of(friend));
            snapshot.commit();
        }
        require(roster.friends().isEmpty() && roster.blockedBy().contains("alice"),
                "a partial refresh preserves events for both requested and unrelated fields");
        try (var snapshot = roster.beginRefresh(true)) {
            snapshot.friends(List.of(friend));
            roster.setBlockedBy("bob", true);
        }
        require(roster.friends().isEmpty() && roster.blockedBy().size() == 2,
                "a failed full refresh discards its response while keeping live events");
    }

    // Two barriers also drain a receipt queued by the initial asynchronous history load.
    private static void drain(MessengerService service) throws Exception {
        for (int i = 0; i < 2; i++) {
            CompletableFuture<Boolean> barrier = new CompletableFuture<>();
            service.sendGlobal("barrier", barrier::complete);
            get(barrier);
        }
    }

    private static final class Api implements MessengerSession.Transport {
        static final HttpResult LOGIN = new HttpResult(201, """
                {"token":"t","user":{"id":"me","username":"Me"}}
                """);
        Supplier<HttpResult> login = () -> LOGIN;
        InputStream stream;
        final AtomicInteger teamReads = new AtomicInteger();
        Supplier<HttpResult> teammates;
        volatile Supplier<HttpResult> globalPost = () -> new HttpResult(422, "{}");
        Supplier<HttpResult> groupPost;
        Function<String, HttpResult> editPoint;
        Supplier<HttpResult> deletePoint;
        Function<String, HttpResult> history;
        BiFunction<String, String, HttpResult> friends;
        Supplier<HttpResult> snapshot = () -> SHARING;
        HttpResult direct = new HttpResult(201, "{\"conversationId\":\"" + CHAT + "\"}");
        volatile HttpResult directs = new HttpResult(200, """
                {"conversations":[{"id":"%s","participant":{"id":"bob","username":"Bob"},
                 "lastMessage":null,"unreadCount":2}]}
                """.formatted(CHAT));
        final Queue<Supplier<HttpResult>> privacy = new ConcurrentLinkedQueue<>();
        final List<String> reads = new ArrayList<>();
        final AtomicInteger creates = new AtomicInteger(), groupReads = new AtomicInteger(), snapshotReads = new AtomicInteger();

        @Override public HttpResult send(String method, String path, String body, String token, int timeoutMs, HttpClient.Version version) {
            if (friends != null && (path.startsWith("/api/chat/friends/") || path.startsWith("/api/chat/users/lookup?"))) {
                return friends.apply(method + " " + path, body);
            }
            if (path.endsWith("/read")) {
                reads.add(body);
                return reads.size() == 1 ? FAILURE : OK;
            }
            if (history != null && path.contains("/messages?limit=")) return history.apply(path);
            if (path.contains("/messages?limit=")) return new HttpResult(200, """
                    {"messages":[{"id":4,"sequence":4,"senderId":"bob","senderUsername":"Bob","text":"test","createdAt":4}]}
                    """);
            return switch (method + " " + path) {
                case "POST /api/chat/challenge" -> new HttpResult(404, "{}");
                case "POST /api/chat/session" -> login.get();
                case "POST /api/chat/global/messages" -> globalPost.get();
                case "POST /api/chat/conversations/" + CHAT + "/messages" -> groupPost.get();
                case "POST /api/chat/conversations/" + CHAT + "/messages/42/point" -> editPoint.apply(body);
                case "POST /api/chat/conversations/" + CHAT + "/messages/42/delete" -> deletePoint.get();
                case "POST /api/chat/conversations" -> direct;
                case "GET /api/chat/conversations" -> directs;
                case "GET /api/chat/teammates" -> {
                    teamReads.incrementAndGet();
                    yield teammates.get();
                }
                case "POST /api/chat/me/privacy" -> privacy.remove().get();
                case "GET /api/chat/bootstrap?history=none" -> {
                    snapshotReads.incrementAndGet();
                    yield snapshot.get();
                }
                case "GET /api/chat/groups" -> {
                    groupReads.incrementAndGet();
                    yield new HttpResult(200, "{\"groups\":[" + GROUP + "],\"invites\":[" + INVITE + "]}");
                }
                case "POST /api/chat/groups" -> {
                    creates.incrementAndGet();
                    yield new HttpResult(201, "{\"group\":{}}");
                }
                case "POST /api/chat/groups/invites/accept" -> FAILURE;
                case "POST /api/chat/groups/invites/decline" -> new HttpResult(599, "{}");
                default -> throw new AssertionError(path);
            };
        }

        @SuppressWarnings("unchecked")
        @Override public HttpResponse<InputStream> openStream(String token) {
            if (stream == null) throw new AssertionError("unexpected live connection");
            return (HttpResponse<InputStream>) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{HttpResponse.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "statusCode" -> 200;
                        case "body" -> stream;
                        case "headers" -> HttpHeaders.of(Map.of("Content-Type", List.of("text/event-stream")),
                                (name, value) -> true);
                        default -> throw new AssertionError(method);
                    });
        }
    }

    private static void await(CountDownLatch signal) {
        try {
            require(signal.await(10, TimeUnit.SECONDS), "timed out waiting for test response");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static <T> T get(CompletableFuture<T> result) throws Exception {
        return result.get(10, TimeUnit.SECONDS);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
