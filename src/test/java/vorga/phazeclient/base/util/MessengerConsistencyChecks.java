package vorga.phazeclient.base.util;

import com.google.gson.JsonParser;
import vorga.phazeclient.implement.messenger.ChatRoster;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.ReadReceipts;

import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
        System.setProperty("phaze.rules.api", "http://127.0.0.1");
        readCoalescing();
        readRecovery();
        staleTeammates();
        stoppedActions();
        directConversationOwnership();
        privacyWrites();
        groupFailures();
        delayedSnapshot(false);
        delayedSnapshot(true);
        partialSnapshots();
        malformedBootstrap();
        pagePriority();
        retryHistory(false);
        retryHistory(true);
        friendOrder();
        System.out.println("Messenger consistency checks passed");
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

    private static void staleTeammates() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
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
        MessengerService service = new MessengerService(new Api());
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

    private static void readRecovery() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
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
        MessengerService service = new MessengerService(api);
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

    private static void privacyWrites() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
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

    private static void groupFailures() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
        AtomicInteger callbacks = new AtomicInteger();
        try {
            rejectGroup(service, "{}", "group.id");
            rejectGroup(service, "{\"id\":\"abc\",\"name\":null}", "group.name");
            rejectGroup(service, "{\"id\":\"abc\",\"name\":\"Test\",\"ownerId\":\" \"}", "group.ownerId");
            rejectGroup(service, GROUP.replace("[]", "[{}]"), "group.members[].id");
            var row = JsonParser.parseString(GROUP).getAsJsonObject();
            row.add("lastMessage", JsonParser.parseString("{\"text\":\"\",\"createdAt\":42}"));
            MessengerService.Group parsed = service.groupOf(row, true, null);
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

    private static void delayedSnapshot(boolean alreadyCounted) throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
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

    private static void friendOrder() {
        ChatRoster roster = new ChatRoster();
        var alice = new MessengerService.Friend("alice", "Alice", 1);
        var bob = new MessengerService.Friend("bob", "Bob", 2);
        var carol = new MessengerService.Friend("carol", "Carol", 3);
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
        MessengerService service = new MessengerService(api);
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
        List<String> data = new ArrayList<>();
        for (int i = 21; i <= 40; i++) {
            data.add("""
                    {"id":%d,"sequence":%d,"senderId":"bob","senderUsername":"Bob","text":"initial","createdAt":1}
                    """.formatted(i, i));
        }
        return new HttpResult(200, "{\"messages\":[" + String.join(",", data) + "]}");
    }

    private static void pagePriority() throws Exception {
        Api api = new Api();
        MessengerService service = new MessengerService(api);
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
        MessengerService service = new MessengerService(api);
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

    private static void partialSnapshots() {
        ChatRoster roster = new ChatRoster();
        var friend = new MessengerService.Friend("bob", "Bob", 1);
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
        final AtomicInteger teamReads = new AtomicInteger();
        Supplier<HttpResult> teammates;
        volatile Supplier<HttpResult> globalPost = () -> new HttpResult(422, "{}");
        Function<String, HttpResult> history;
        Supplier<HttpResult> snapshot = () -> SHARING;
        HttpResult direct = new HttpResult(201, "{\"conversationId\":\"" + CHAT + "\"}");
        final Queue<Supplier<HttpResult>> privacy = new ConcurrentLinkedQueue<>();
        final List<String> reads = new ArrayList<>();
        final AtomicInteger creates = new AtomicInteger(), groupReads = new AtomicInteger(), snapshotReads = new AtomicInteger();

        @Override public HttpResult send(String method, String path, String body, String token, int timeoutMs, HttpClient.Version version) {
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
                case "POST /api/chat/session" -> new HttpResult(201, """
                        {"token":"t","user":{"id":"me","username":"Me"}}
                        """);
                case "POST /api/chat/global/messages" -> globalPost.get();
                case "POST /api/chat/conversations" -> direct;
                case "GET /api/chat/conversations" -> new HttpResult(200, """
                        {"conversations":[{"id":"%s","participant":{"id":"bob","username":"Bob"},
                         "lastMessage":null,"unreadCount":2}]}
                        """.formatted(CHAT));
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

        @Override public HttpResponse<InputStream> openStream(String token) {
            throw new AssertionError("unexpected live connection");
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
