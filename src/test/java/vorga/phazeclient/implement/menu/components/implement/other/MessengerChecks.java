package vorga.phazeclient.implement.menu.components.implement.other;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.messenger.ChatWorld;
import vorga.phazeclient.implement.messenger.MessageStore;
import vorga.phazeclient.implement.messenger.MessengerPayloads;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPOutputStream;

public final class MessengerChecks {
    private static final List<String> calls = new CopyOnWriteArrayList<>();
    private static final CountDownLatch closeStreams = new CountDownLatch(1);
    private static final AtomicInteger sessionFailures = new AtomicInteger();
    private static final AtomicInteger transientMessageFailures = new AtomicInteger();
    private static final AtomicInteger historyFailures = new AtomicInteger();
    private static final AtomicInteger malformedFriendResponses = new AtomicInteger();
    private static final AtomicInteger missingCompressionHeaders = new AtomicInteger();
    private static volatile int bootstrapStatus = 200;
    private static volatile boolean gzipResponses;
    private static volatile boolean fullHistoryPages;
    private static volatile boolean signedLoginRecovery;
    private static final List<String> signedChallenges = new CopyOnWriteArrayList<>();
    private static final String SAVED_GROUP_ID = "1234567890abcdef1234567890abcdef";
    private static int checks;

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/", MessengerChecks::handle);
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "messenger-check-api");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        System.setProperty("phaze.rules.api", "http://127.0.0.1:" + server.getAddress().getPort());
        try {
            composer();
            textLayout();
            timeline();
            mentions();
            actionOwnership();
            historyMerge();
            sendFailures();
            friendRequests();
            errorLines();
            serverModeration();
            socialFeatures();
            startupState();
            malformedStatePart();
            compressedResponses();
            signedSessionRecovery();
        } finally {
            closeStreams.countDown();
            server.stop(0);
            MessengerService.getInstance().stop();
        }
        System.out.println("Messenger checks passed: " + checks);
        System.exit(0);
    }

    private static void textLayout() {
        AtomicInteger probes = new AtomicInteger();
        MessengerTextLayout layout = new MessengerTextLayout((text, size) -> {
            probes.incrementAndGet();
            return text.codePointCount(0, text.length()) * size;
        });
        Object font = new Object();
        String face = "😀";
        String input = face.repeat(255);
        MessengerTextLayout.Range tail = layout.visible(input, input.length(), 10, 1, font);
        check(tail.start() == 490 && tail.end() == 510 && tail.text().equals(face.repeat(10)),
                "long composed text keeps the end of the draft without splitting surrogate pairs");
        check(probes.getAndSet(0) <= 10, "a long draft uses logarithmic width probes");
        check(layout.visible(input, input.length(), 10, 1, font) == tail && probes.get() == 0,
                "redrawing an unchanged draft reuses the visible slice without measuring it");
        check(layout.visible(input, input.length(), 10, 1, new Object()) != tail && probes.get() > 0,
                "a font replacement invalidates the input measurements");
        MessengerTextLayout.Range middle = layout.visible(input, 240, 10, 1, font);
        check(middle.start() == 230 && middle.end() == 250, "a caret in the middle retains 55 percent left context");
        check(layout.nearest(middle, -1, 1) == 230 && layout.nearest(middle, 1.5F, 1) == 232
                        && layout.nearest(middle, 1.6F, 1) == 234 && layout.nearest(middle, 100, 1) == 250,
                "clicks choose a whole glyph boundary inside the drawn slice");
        check(layout.visible(input, 240, 0, 1, font).text().isEmpty(), "a collapsed field has an empty visible slice");
        probes.set(0);
        check(layout.fitSingleLine(input, 5, 1, "...").equals(face.repeat(2) + "...") && probes.get() <= 10,
                "an overflowing preview reserves the suffix in logarithmic width probes");
        check(layout.fitSingleLine(input, 2, 1, "...").isEmpty() && layout.fitSingleLine(input, 3, 1, "...").equals("..."),
                "even very narrow previews stay inside the available width");
        check(layout.fitSingleLine("a\nb", 3, 1, "...").equals("a b"), "short text keeps its full normalized line");
    }

    private static void composer() {
        MessageComposer editor = new MessageComposer();
        editor.replaceSelection(" \t\u2003");
        check(!editor.canSend(1L) && editor.idle(1L), "whitespace cannot start a text send or lock attachments");
        editor.selectAll();
        editor.replaceSelection("a😀b");
        editor.moveBy(-1, false);
        editor.moveBy(-1, true);
        check(editor.selectedText().equals("😀"), "selection keeps a supplementary character intact");
        editor.delete(true);
        check(editor.text().equals("ab") && editor.cursor() == 1, "backspace removes the selection");
        editor.delete(false);
        check(editor.text().equals("a"), "delete removes the following character");
        editor.selectAll();
        editor.replaceSelection("😀".repeat(255));
        editor.replaceSelection("x");
        check(editor.text().equals("😀".repeat(255)), "the 255 character limit counts code points");
        editor.selectAll();
        editor.replaceSelection("@te now");
        editor.moveTo(3, false);
        check(editor.applyMention(0, "Tester") && editor.text().equals("@Tester now") && editor.cursor() == 8,
                "mention completion reuses an existing space");
        var previous = editor.beginSend();
        editor.reset();
        editor.replaceSelection("other chat");
        var current = editor.beginSend();
        previous.accept(true);
        editor.delete(true);
        check(editor.applyResult(1L) == null && editor.pending() && editor.text().equals("other chat"),
                "a late completion cannot affect another chat's pending draft");
        current.accept(false);
        check(editor.applyResult(2L) == MessageComposer.Result.FAILED && editor.canSend(2L),
                "failed sends keep the draft editable without a cooldown");
        editor.beginSend().uploadFailed();
        check(editor.applyResult(3L) == MessageComposer.Result.UPLOAD_FAILED && editor.canSend(3L),
                "failed uploads unlock the draft");
        editor.beginSend().accept(true);
        check(editor.applyResult(4L) == MessageComposer.Result.SENT && editor.text().isEmpty()
                        && !editor.idle(5_003L) && editor.idle(5_004L), "success clears and starts the five-second cooldown");
    }

    private static void mentions() {
        MessageComposer editor = new MessageComposer();
        AtomicInteger scans = new AtomicInteger();
        MessengerMentions menu = new MessengerMentions(candidates -> {
            scans.incrementAndGet();
            candidates.offer("me", "Self");
            candidates.offer("one", "Alice");
            candidates.offer("duplicate", "ALICE");
            for (String name : List.of("Bob", "Bobby", "Carl", "Dan", "Eva")) {
                if (candidates.offer(name, name)) break;
            }
        }, "me"::equals);
        editor.replaceSelection("mail@bob");
        check(!menu.update(editor, "first") && scans.get() == 0, "embedded @ does not scan the roster");
        editor.reset();
        editor.replaceSelection("@");
        check(menu.update(editor, "first") && menu.size() == 5 && menu.get(0).username().equals("Alice")
                        && menu.get(1).username().equals("Bob") && menu.get(4).username().equals("Dan"),
                "mention list excludes self, folds duplicates and keeps the first five matches");
        menu.select(-1);
        check(menu.update(editor, "first") && scans.get() == 1 && menu.index() == 4,
                "an unchanged frame preserves the selection without scanning candidates");
        menu.dismiss();
        check(!menu.update(editor, "first") && scans.get() == 1, "Escape dismisses the current menu");
        check(menu.update(editor, "second"), "the same @ offset in another chat is not dismissed");
        menu.dismiss();
        editor.reset();
        editor.replaceSelection("@b");
        check(menu.update(editor, "second") && menu.size() == 2, "a new mention at the same offset reopens the menu");
        editor.selectAll();
        check(!menu.apply(editor, 0) && !menu.update(editor, "second"), "select all hides completions without moving the cursor");
        editor.moveTo(editor.cursor(), false);
        check(menu.update(editor, "second") && !menu.update(editor, null) && menu.update(editor, "second"),
                "unchanged text can regain focus");
        editor.replaceSelection("obb");
        check(!menu.apply(editor, 0) && !editor.applyMention(0, "Bob") && editor.text().equals("@bobb"),
                "a stale completion cannot erase keys typed since the previous frame");
        check(menu.update(editor, "second") && menu.size() == 1 && menu.apply(editor, 0)
                        && editor.text().equals("@Bobby "), "completion uses the new prefix");
        editor.reset();
        editor.replaceSelection("@bob");
        editor.beginSend();
        check(!menu.update(editor, "second") && !editor.applyMention(0, "Bob"), "pending sends reject completions");
        editor.reset();
        editor.replaceSelection("@" + "a".repeat(17));
        check(editor.mentionStart() == -1, "mention scanning stops after sixteen name characters");
    }

    private static void actionOwnership() {
        String[] status = {"old"};
        MessengerActions ui = new MessengerActions(() -> status[0]);
        check(!ui.confirm("kick", "team", "first", 10L) && !ui.confirm("kick", "team", "second", 12L)
                        && !ui.confirm("kick", "other", "second", 15L), "confirmation is bound to the group and member");
        check(ui.confirm("kick", "other", "second", 20L) && !ui.confirm("kick", "other", "second", 21L)
                        && !ui.confirm("kick", "other", "second", 3_021L), "confirmation expires and can only be consumed once");
        ui.detachAll();
        check(!ui.armed("kick", "other", "second", 3_022L), "closing a screen cancels confirmation");
        StringBuilder events = new StringBuilder();
        var first = ui.form.<String>begin((id, detail) -> events.append("obsolete"));
        ui.form.detach();
        var second = ui.form.<String>begin((id, detail) -> events.append(id).append(detail));
        first.accept("previous");
        ui.drain();
        check(events.isEmpty() && ui.form.pending(), "an old response cannot dismiss the replacement form");
        second.accept("new");
        status[0] = "changed";
        check(events.isEmpty() && ui.form.pending(), "workers only publish to their own attempt");
        ui.drain();
        ui.drain();
        check(events.toString().equals("newold") && !ui.form.pending(), "the UI consumes one result with its original status");
        events.setLength(0);
        var oldChat = ui.navigation.<String>begin((id, detail) -> events.append(id));
        oldChat.accept("old");
        ui.navigation.<String>begin((id, detail) -> events.append(id)).accept("current");
        var oldProfile = ui.profile.<Boolean>begin((ok, detail) -> events.append("clear"));
        ui.profile.detach();
        oldProfile.accept(true);
        ui.drain();
        check(events.toString().equals("current"), "changing profile or conversation also drops already queued results");
        events.setLength(0);
        var batch = ui.inviteBatch(Set.of("a", "b", "c"), (retry, error) -> {
            check(retry.equals(Set.of("b")), "only unsuccessful invitees remain selected");
            events.append(error);
        });
        status[0] = "invite failed";
        batch.accept("b", false);
        batch.accept("b", true);
        batch.accept("a", true);
        ui.drain();
        check(ui.form.pending() && events.isEmpty(), "duplicates cannot finish an incomplete invitation batch");
        status[0] = "Online";
        batch.accept("c", true);
        ui.drain();
        check(!ui.form.pending() && events.toString().equals("invite failed"), "later successes keep the first invitation error");
        var nick = ui.nick.<Boolean>begin((ok, detail) -> events.append("clear"));
        ui.detachAll();
        nick.accept(true);
        ui.drain();
        check(!ui.nick.pending() && events.toString().equals("invite failed"), "closing the view detaches old nick callbacks");
    }

    private static MessengerService.Message row(long id, String text) {
        return new MessengerService.Message(id, id, "bob", "Bob", text, null, id);
    }

    private static void historyMerge() {
        MessageStore store = new MessageStore();
        String global = MessengerService.GLOBAL_CONVERSATION_ID;
        try (var refresh = store.beginRefresh()) {
            store.append("chat", row(4, "live"));
            store.append(global, row(8, "live"));
            List<MessengerService.Message> before = store.get("chat");
            check(!store.hasHistory("chat"), "a live event is not a complete history");
            store.edit("chat", row(2, "newer"));
            store.delete("chat", 3L);
            store.edit("chat", row(4, "updated"));
            store.removeConversation("gone");
            refresh.install("gone", List.of(row(1, "stale")));
            refresh.install("chat", List.of(row(3, "deleted"), row(2, "old"), row(1, "first"), row(1, "first")));
            refresh.install(global, List.of(row(7, "history")));
            check(before.equals(List.of(row(4, "live"))), "published snapshots never change under readers");
            check(store.hasHistory("chat") && store.get("chat").equals(List.of(row(1, "first"), row(2, "newer"), row(4, "updated"))),
                    "history merges concurrent adds, edits and deletes in ID order");
            check(store.get(global).equals(List.of(row(7, "history"), row(8, "live"))), "global events survive a history request");
            check(!store.hasHistory("gone") && store.get("gone").isEmpty(), "history cannot restore a removed group");
            store.append("new", row(5, "live"));
            refresh.retainConversations(java.util.Set.of("chat"));
            check(!store.get("new").isEmpty(), "bootstrap preserves a chat discovered by the stream");
        }
        int version = store.version();
        check(!store.append("chat", row(4, "echo")) && store.version() == version
                        && store.get("chat").getLast().text().equals("updated"), "an HTTP/SSE echo cannot undo an edit");
        for (int i = 5; i < 120; i++) store.append("chat", row(i, "live"));
        check(store.get("chat").size() == 100 && store.get("chat").getFirst().id() == 20,
                "only the most recent 100 messages are retained");
    }

    private static void sendFailures() throws Exception {
        MessengerService service = isolatedService();
        List<Boolean> results = new CopyOnWriteArrayList<>();
        int before = calls.size();
        try {
            service.sendGlobal(" \t ", results::add);
            service.send("chat", "\u2003", results::add);
            service.send(null, "x", results::add);
            service.sendWithAttachment("chat", null, new JsonObject(), results::add);
            service.editPoint("chat", 1L, " ", new JsonObject(), results::add);
            service.deletePoint("chat", 0L, results::add);
            check(results.equals(java.util.Collections.nCopies(6, false)) && calls.size() == before,
                    "every invalid send completes once without opening a session");
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            service.sendGlobal("malformed acknowledgement", result::complete);
            check(!result.get(10, TimeUnit.SECONDS) && service.getGlobalMessages().isEmpty(),
                    "an incomplete HTTP success response fails the send and unlocks the input");
        } finally {
            service.stop();
        }
        service.sendGlobal("after shutdown", results::add);
        check(results.equals(java.util.Collections.nCopies(7, false)), "a rejected task also completes once");
    }

    private static void friendRequests() throws Exception {
        MessengerService service = MessengerService.getInstance();

        check(send(service, "bob"), "a request to a known player succeeds");
        check(calls.contains("POST /api/chat/friends/requests bob"), "the request is sent by user id, without a nickname lookup");
        check(calls.stream().noneMatch(call -> call.contains("/users/lookup")), "no nickname lookup is needed");
        check("Friend request sent".equals(service.getStatus()), "status reports the sent request");
        check(MessengerFeedback.inputErrorFor(service.getStatus(), service.getStatusChangedAt(),
                System.currentTimeMillis()) == null, "a sent request is not shown as a send error");

        check(service.hasSentFriendRequest("bob"), "the sent request is remembered");
        int before = calls.size();
        check(send(service, "bob"), "a repeated request is not a failure");
        check(calls.size() == before, "a repeated request is answered locally, without traffic");
        check("Friend request pending".equals(service.getStatus()), "a repeated request reports the pending one");
        check(MessengerFeedback.friendRequestNotice(service.getStatus(), 0L).text()
                .equals(Lang.t("messenger.friend_request_already_sent")), "the player is told the request was already sent");

        check(send(service, "dave"), "a request the server already holds is not a failure");
        check("Friend request pending".equals(service.getStatus()), "the server's pending answer is reported as already sent");
        check(service.hasSentFriendRequest("dave"), "the server's pending answer is remembered too");

        check(!send(service, "spam"), "a rate-limited request fails");
        check(MessengerFeedback.actionErrorFor(service.getStatus())
                .equals(Lang.t("messenger.error_friend_slowdown")), "the rate limit has its own message");

        check(send(service, "friend"), "a request to an existing friend is not a failure");
        check("Friend added".equals(service.getStatus()), "an existing friendship is reported as added");

        check(!send(service, "ghost"), "a request to an unavailable player fails");
        check(MessengerFeedback.actionErrorFor(service.getStatus())
                .equals(Lang.t("messenger.error_friend_unavailable")), "an unavailable player gets a specific error");

        service.refreshRequestsAsync();
        waitFor(() -> !service.getRequests().isEmpty(), "incoming requests load");
        calls.clear();
        check(send(service, "carol"), "adding a player who already asked us succeeds");
        check(calls.contains("POST /api/chat/friends/accept 7"), "their pending request is accepted instead of crossed");
        check(calls.stream().noneMatch(call -> call.startsWith("POST /api/chat/friends/requests")),
                "no second request is created");
        check(service.getRequests().isEmpty(), "the accepted request leaves the list");
        check(service.getFriends().stream().anyMatch(friend -> friend.id().equals("carol")), "the player becomes a friend");

        calls.clear();
        check(service.isSelf("me"), "the local player is recognised");
        check(!send(service, "me"), "a request to yourself is refused");
        check(calls.isEmpty(), "a request to yourself never reaches the server");
        MessengerFeedback.ActionMessage self = MessengerFeedback.friendRequestFailure(service.getStatus(), 0L);
        check(self.text().equals(Lang.t("messenger.friend_request_self")), "the player is told they can't add themselves");
        check(self.color() == 0xFFE8C468, "the self request notice is amber");
        check(MessengerFeedback.inputErrorFor(service.getStatus(), System.currentTimeMillis(),
                System.currentTimeMillis()) == null, "a refused friend request is not a send error");
    }

    private static void serverModeration() throws Exception {
        MessengerService service = MessengerService.getInstance();
        calls.clear();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        service.sendGlobal("сука", result::complete);
        check(!result.get(10, TimeUnit.SECONDS), "the server's refusal fails the send");
        check(calls.contains("POST /api/chat/global/messages"), "the client no longer filters: the server decides");
        long now = System.currentTimeMillis();
        check(Lang.t("messenger.mod_abuse").equals(MessengerFeedback.inputErrorFor(service.getStatus(),
                service.getStatusChangedAt(), now)), "the player is told why");
        check(MessengerFeedback.isModerationStatus(service.getStatus()), "a moderation refusal is shown in amber");
        check(MessengerFeedback.inputErrorFor(service.getStatus(), service.getStatusChangedAt(),
                service.getStatusChangedAt() + 5_000L) == null, "the moderation notice disappears after 5 seconds");
        for (String[] reason : new String[][] {{"hate", "messenger.mod_hate"}, {"politics", "messenger.mod_politics"},
                {"advertising", "messenger.mod_ads"}, {"spam", "messenger.mod_spam"}, {"repeated_flood", "messenger.mod_flood"}}) {
            check(Lang.t(reason[1]).equals(MessengerFeedback.moderationText(reason[0])), "server reason " + reason[0]);
        }
    }

    private static final String GROUP_ID = "abcdef0123456789abcdef0123456789";
    private static final String JOINED_ID = "fedcba9876543210fedcba9876543210";

    private static void mentionsAndSharedPoints(MessengerService service, MessengerService.Message card) throws Exception {
        check(service.mentionsMe("@Tester глянь") && service.mentionsMe("эй, @tester!") && service.mentionsMe("(@TESTER)"),
                "a mention matches the nick case-insensitively at word bounds");
        check(!service.mentionsMe("@Tester2 нет") && !service.mentionsMe("mail@Tester") && !service.mentionsMe("Tester")
                && !service.mentionsMe("@") && !service.mentionsMe(null), "longer names, e-mail-like text and plain names are not mentions");

        check(service.sharedPoints().stream().anyMatch(point -> point.message().id() == card.id()),
                "a point card from a group is a shared point");
        java.lang.reflect.Method handle = MessengerService.class.getDeclaredMethod("handleEvent", String.class, String.class);
        handle.setAccessible(true);
        long id = 777L;
        String point = "\"attachment\":{\"type\":\"waypoint\",\"serverKey\":\"" + "a".repeat(64) + "\","
                + "\"dimension\":\"minecraft:overworld\",\"x\":10,\"y\":64,\"z\":-5}";
        handle.invoke(service, "message", "{\"conversationId\":\"" + JOINED_ID + "\",\"message\":{\"id\":" + id
                + ",\"sequence\":2,\"senderId\":\"carol\",\"senderUsername\":\"Carol\",\"text\":\"База\",\"createdAt\":1," + point + "}}");
        check(service.sharedPoints().stream().anyMatch(shared -> shared.message().id() == id),
                "a new point card is shared at once");
        int version = service.messagesVersion();
        String moved = "{\"conversationId\":\"" + JOINED_ID + "\",\"message\":{\"id\":" + id + ",\"sequence\":2,"
                + "\"senderId\":\"carol\",\"senderUsername\":\"Carol\",\"text\":\"Шахта\",\"createdAt\":1,"
                + "\"attachment\":{\"type\":\"waypoint\",\"serverKey\":\"" + "a".repeat(64) + "\","
                + "\"dimension\":\"minecraft:overworld\",\"x\":99,\"y\":64,\"z\":-5,\"color\":1193046,\"display\":5}}}";
        handle.invoke(service, "message_update", moved);
        MessengerService.Message updated = service.getMessages(JOINED_ID).stream()
                .filter(message -> message.id() == id).findFirst().orElseThrow();
        check(updated.text().equals("Шахта") && updated.attachment().x() == 99 && updated.attachment().color() == 1193046
                && service.messagesVersion() > version, "an edit from its author replaces the card in place");
        check(service.sharedPoints().stream().anyMatch(shared -> shared.message().attachment().x() == 99),
                "the shared world list follows the edit");
        handle.invoke(service, "message_update", moved.replace("\"id\":" + id, "\"id\":987654"));
        check(service.getMessages(JOINED_ID).stream().noneMatch(message -> message.id() == 987654L),
                "an edit of a message we never had is ignored");
        handle.invoke(service, "message_delete", "{\"conversationId\":\"" + JOINED_ID + "\",\"messageId\":" + id + "}");
        check(service.getMessages(JOINED_ID).stream().noneMatch(message -> message.id() == id)
                && service.sharedPoints().stream().noneMatch(shared -> shared.message().id() == id),
                "a deleted card leaves the chat and the world");
    }

    private static void timeline() {
        AtomicInteger measurements = new AtomicInteger();
        MessageTimeline layout = new MessageTimeline((text, size) -> {
            measurements.incrementAndGet();
            return text.codePointCount(0, text.length()) * 5.0F;
        });
        var first = new MessengerService.Message(1, 1, "a", "A", "one", null, 1);
        var second = new MessengerService.Message(2, 2, "b", "B", "two", null, 2);
        var third = new MessengerService.Message(3, 3, "b", "B", "three", null, 3);
        var fourth = new MessengerService.Message(4, 4, "a", "A", "four", null, 4);
        var rows = List.of(first, second, third);
        List<MessengerService.Friend> visible = List.of();
        layout.layout("chat", rows, visible, 100, "hidden", 0, 22);
        check(layout.size() == 3 && layout.top() == -44, "new chat begins at the last row");
        layout.scrollBy(1);
        int measured = measurements.get();
        layout.layout("chat", rows, visible, 100, "hidden", 0, 22);
        check(layout.top() == -22 && measurements.get() == measured, "scroll reuses wrapping and row heights");
        var tail = layout.row(2);
        var next = List.of(second, third, fourth);
        check(!layout.matches("chat", next, visible, 100, "hidden"), "a changed history cannot receive a stale click");
        layout.layout("chat", next, visible, 100, "hidden", 0, 22);
        check(layout.top() == 0 && layout.row(1) == tail && measurements.get() == measured + 1,
                "evicting an old row preserves the reader position and measures only the new row");
        var blocked = List.of(new MessengerService.Friend("b", "B", 0));
        layout.layout("chat", next, blocked, 100, "hidden", 0, 22);
        check(layout.row(0).hidden && layout.row(0).lines.equals(List.of("hidden")), "muting refreshes cached text");
        layout.layout("chat", next, blocked, 100, "скрыто", 0, 22);
        check(layout.row(0).lines.equals(List.of("скрыто")), "language changes refresh hidden messages");
        layout.layout("other", next, visible, 100, "hidden", 0, 22);
        check(layout.top() == -44 && !layout.row(0).hidden, "a different chat starts with its own scroll and block state");
        layout.reset();
        check(layout.size() == 0 && !layout.matches("other", next, visible, 100, "hidden"), "closed chat clears hits");
        check(MessengerAttachments.itemAt(12, 45, 0, 100) == -1 && MessengerAttachments.itemAt(1, 48, 0, 100) == -1,
                "attachment popup padding cannot send a waypoint");
        check(MessengerAttachments.itemAt(9, 46, 0, 100) == 0 && MessengerAttachments.itemAt(9, 62, 0, 100) == 1
                        && MessengerAttachments.itemAt(9, 78, 0, 100) == 2 && MessengerAttachments.itemAt(9, 94, 0, 100) == -1,
                "attachment item bounds match all three rendered rows");
    }

    private static void pointCardServerNames() {
        String host = "mc.example.net";
        String key = ChatWorld.keyOf(host);
        var death = new ChatWorld.Point(key, "A", "minecraft:the_nether", 1, 2, 3);
        check(death.matchesWorld(key, "A") && !death.matchesWorld(key, "B") && !death.matchesWorld(key, null)
                        && !death.matchesWorld("another", "A"),
                "a death from a different realm or server must not be offered in this world");
        var plain = new ChatWorld.Point(key, null, "minecraft:overworld", 1, 2, 3);
        check(plain.matchesWorld(key, null) && !plain.matchesWorld(key, "A"), "servers without realms still match");
        String base = "{\"type\":\"waypoint\",\"dimension\":\"minecraft:overworld\",\"x\":1,\"y\":2,\"z\":3,";
        for (String coordinate : List.of("-2147483648", "4294967297", "1.5")) {
            String invalid = base.replace("\"x\":1", "\"x\":" + coordinate) + "\"serverKey\":\"" + key + "\"}";
            check(MessengerPayloads.attachmentOf(JsonParser.parseString(invalid)) == null,
                    "waypoints cannot wrap, overflow or truncate coordinates: " + coordinate);
        }
        MessengerService.Attachment named = MessengerPayloads.attachmentOf(JsonParser.parseString(
                base + "\"serverKey\":\"" + key + "\",\"server\":\"" + host + "\",\"color\":9366475,\"display\":5}"));
        check(named != null && host.equals(named.server()) && named.color() == 9366475 && named.display() == 5,
                "a named, styled card keeps its server, colour and switches");
        MessengerService.Attachment spoofed = MessengerPayloads.attachmentOf(JsonParser.parseString(
                base + "\"serverKey\":\"" + "a".repeat(64) + "\",\"server\":\"" + host + "\",\"color\":99999999,\"display\":40}"));
        check(spoofed != null && spoofed.server() == null && spoofed.color() == -1 && spoofed.display() == -1,
                "a server name that is not the card's server, and out-of-range styles, are dropped");
        MessengerService.Attachment malformed = MessengerPayloads.attachmentOf(JsonParser.parseString(
                base + "\"serverKey\":\"" + key + "\",\"server\":{\"x\":1}}"));
        check(malformed != null && malformed.server() == null, "a non-text server name is ignored");
        MessengerService.Attachment missing = MessengerPayloads.attachmentOf(JsonParser.parseString(
                "{\"type\":\"waypoint\",\"serverKey\":\"" + key + "\"}"));
        check(missing == null, "a card without coordinates is dropped instead of throwing");
    }

    private static void socialFeatures() throws Exception {
        MessengerService service = MessengerService.getInstance();
        waitFor(() -> service.getOutgoingRequests().stream().anyMatch(request -> request.targetId().equals("erin")),
                "outgoing requests load with the incoming ones");
        check(service.hasSentFriendRequest("erin"), "an outgoing request from the server counts as sent");
        CompletableFuture<Boolean> cancelled = new CompletableFuture<>();
        service.cancelFriendRequest(9L, cancelled::complete);
        check(cancelled.get(10, TimeUnit.SECONDS), "the requester can withdraw");
        check(calls.contains("POST /api/chat/friends/cancel 9"), "cancel is sent by request id");
        check(service.getOutgoingRequests().isEmpty() && !service.hasSentFriendRequest("erin"),
                "the withdrawn request leaves the list");

        CompletableFuture<String> created = new CompletableFuture<>();
        service.createGroup("  Squad ", List.of("carol"), created::complete);
        check(GROUP_ID.equals(created.get(10, TimeUnit.SECONDS)), "a created group reports its id");
        check(lastBody.contains("\"name\":\"Squad\"") && lastBody.contains("carol"), "the name is trimmed, invites ride along");
        MessengerService.Group group = service.getGroup(GROUP_ID);
        check(group != null && group.member("me").isOwner(), "the creator is the owner");

        CompletableFuture<String> joined = new CompletableFuture<>();
        service.acceptGroupInvite(4L, joined::complete);
        check(JOINED_ID.equals(joined.get(10, TimeUnit.SECONDS)), "accepting an invite joins its group");
        waitFor(() -> !service.getMessages(JOINED_ID).isEmpty(), "the joined group's history loads");
        MessengerService.Message card = service.getMessages(JOINED_ID).get(0);
        check(card.attachment() != null && card.attachment().isPoint() && card.attachment().x() == 10,
                "a waypoint card is parsed");
        check(card.attachment().server() == null && card.attachment().color() == -1 && card.attachment().display() == -1,
                "a plain card has no server name or style");
        pointCardServerNames();
        mentionsAndSharedPoints(service, card);
        check(card.sequence() == 3L, "messages keep their sequence for read markers");
        check(service.getMessages(JOINED_ID).get(1).attachment() == null, "an unknown card type is dropped, not guessed");

        calls.clear();
        service.selectConversation(JOINED_ID);
        waitFor(() -> calls.contains("POST /api/chat/conversations/" + JOINED_ID + "/read"), "opening a conversation reads it");
        check(lastBody.contains("\"sequence\":4"), "the read marker is the newest message");
        int before = calls.size();
        service.markRead(JOINED_ID);
        Thread.sleep(100L);
        check(calls.size() == before, "an already-read conversation costs no request");
        service.selectConversation(null);

        CompletableFuture<Boolean> privacy = new CompletableFuture<>();
        service.setShareServer(true, privacy::complete);
        check(privacy.get(10, TimeUnit.SECONDS) && service.isSharingServer(), "sharing the server is saved");

        service.refreshTeammatesAsync();
        waitFor(() -> service.getTeammates().contains("bob"), "teammates load lower-cased for name matching");
    }

    private static void errorLines() {
        long now = 1_000_000L;
        for (String ok : List.of("Online", "Offline", "Messenger reconnecting", "Friend request sent",
                "Friend request pending", "Friend added", "Friend removed", "Friend request declined", "User unblocked")) {
            check(MessengerFeedback.inputErrorFor(ok, now, now) == null, "not an error: " + ok);
        }
        check(Lang.t("messenger.error_send").equals(MessengerFeedback.inputErrorFor("Send failed", now, now)),
                "a failed send is shown");
        check(MessengerFeedback.inputErrorFor("Send failed", now, now + 4_999L) != null, "an error stays for 5 seconds");
        check(MessengerFeedback.inputErrorFor("Send failed", now, now + 5_000L) == null, "an error disappears after 5 seconds");
        check(MessengerFeedback.inputErrorFor("chat_slow_down", now, now + 1_000L)
                .equals(Lang.t("messenger.error_slowmode")), "slowmode keeps its own message");
    }

    private static boolean send(MessengerService service, String userId) throws Exception {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        service.sendFriendRequest(userId, result::complete);
        return result.get(10, TimeUnit.SECONDS);
    }

    private static MessengerService isolatedService() throws Exception {
        var constructor = MessengerService.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static void startupState() throws Exception {
        calls.clear();
        MessengerService healthy = isolatedService();
        try {
            healthy.start();
            waitFor(healthy::isConnected, "a healthy startup opens the stream");
            check(healthy.getGroup(SAVED_GROUP_ID) != null && healthy.getGlobalMessages().size() == 1,
                    "bootstrap restores saved groups and global history");
            check(healthy.getMessages(SAVED_GROUP_ID).size() == 1, "bootstrap restores group history");
            check(calls.stream().filter(call -> call.equals("GET /api/chat/bootstrap")).count() == 1,
                    "a healthy launch needs only one snapshot");
            check(calls.contains("GET /api/chat/events")
                            && calls.indexOf("GET /api/chat/events") < calls.indexOf("GET /api/chat/bootstrap"),
                    "subscribe before bootstrap to receive updates during the first history load");
        } finally {
            healthy.stop();
        }

        bootstrapStatus = 503;
        calls.clear();
        MessengerService fallback = isolatedService();
        try {
            fallback.start();
            waitFor(fallback::isConnected, "the fallback startup opens the stream");
            check(fallback.getGroup(SAVED_GROUP_ID) != null,
                    "fallback restores saved groups when bootstrap fails");
            check(fallback.getGlobalMessages().size() == 1, "fallback restores saved global messages");
            fallback.selectConversation(SAVED_GROUP_ID);
            waitFor(() -> fallback.getMessages(SAVED_GROUP_ID).size() == 1,
                    "a saved group's history loads after fallback");
        } finally {
            fallback.stop();
        }

        historyFailures.set(2);
        calls.clear();
        MessengerService retry = isolatedService();
        try {
            retry.start();
            waitFor(retry::isConnected, "the stream stays available after a history failure");
            waitFor(() -> retry.getGlobalMessages().size() == 1,
                    "failed history loading recovers while the stream remains connected", 20_000L);
            check(retry.getGroup(SAVED_GROUP_ID) != null, "history recovery keeps saved groups");
            check(calls.stream().filter(call -> call.equals("GET /api/chat/events")).count() == 1,
                    "recovering the snapshot does not need a stream disconnect");
            check(calls.stream().filter(call -> call.equals("GET /api/chat/global/messages")).count() == 3,
                    "a scheduled retry restores history after both startup and connect-time failures");
        } finally {
            retry.stop();
        }

        bootstrapStatus = 200;
        sessionFailures.set(1);
        calls.clear();
        MessengerService lateSession = isolatedService();
        try {
            lateSession.start();
            waitFor(lateSession::isConnected, "the stream retries the initial failed login");
            waitFor(() -> lateSession.getGroup(SAVED_GROUP_ID) != null
                            && lateSession.getGlobalMessages().size() == 1,
                    "a session recovered by the stream still loads the initial snapshot");
            check(calls.stream().filter(call -> call.equals("POST /api/chat/session")).count() == 2,
                    "a temporary session failure is retried immediately once");
        } finally {
            lateSession.stop();
        }

        calls.clear();
        transientMessageFailures.set(1);
        MessengerService noDuplicate = isolatedService();
        try {
            noDuplicate.start();
            waitFor(noDuplicate::isConnected, "the messenger is ready for the non-idempotent write check");
            calls.clear();
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            noDuplicate.sendGlobal("network retry safety", result::complete);
            check(!result.get(10, TimeUnit.SECONDS), "a failed message write reports failure");
            check(calls.stream().filter(call -> call.equals("POST /api/chat/global/messages")).count() == 1,
                    "an ambiguous message write is never automatically repeated");
        } finally {
            noDuplicate.stop();
            transientMessageFailures.set(0);
        }
    }

    private static void malformedStatePart() throws Exception {
        bootstrapStatus = 503;
        malformedFriendResponses.set(2);
        calls.clear();
        MessengerService service = isolatedService();
        try {
            service.start();
            waitFor(service::isConnected, "a malformed friends response still permits the stream");
            waitFor(() -> calls.stream().filter(call -> call.equals("GET /api/chat/global/messages")).count() == 2
                            && service.getGroup(SAVED_GROUP_ID) != null && service.getGlobalMessages().size() == 1,
                    "both fallback passes reach groups and history after malformed friends");
            check(!service.getRequests().isEmpty(), "other social endpoints survive malformed friends");
        } finally {
            service.stop();
            malformedFriendResponses.set(0);
            bootstrapStatus = 200;
        }
    }

    private static void compressedResponses() throws Exception {
        calls.clear();
        missingCompressionHeaders.set(0);
        gzipResponses = true;
        fullHistoryPages = true;
        MessengerService service = isolatedService();
        try {
            service.start();
            waitFor(service::isConnected, "a gzip-compressed session and snapshot open the stream");
            check(service.getGroup(SAVED_GROUP_ID) != null && service.getMessages(SAVED_GROUP_ID).size() == 1
                            && service.getGlobalMessages().size() == 100
                            && service.getGlobalMessages().get(0).id() == 1
                            && service.getGlobalMessages().get(99).id() == 100,
                    "compressed paged history restores all 100 messages in order");
            check(calls.stream().noneMatch(call -> call.equals("GET /api/chat/friends")),
                    "a compressed snapshot needs no compatibility fallback");
            check(!send(service, "spam") && "friend_request_slow_down".equals(service.getStatus()),
                    "compressed HTTP errors retain their status and JSON error code");
            check(missingCompressionHeaders.get() == 0, "JSON requests advertise gzip support");
        } finally {
            service.stop();
            gzipResponses = false;
            fullHistoryPages = false;
        }
    }

    private static void signedSessionRecovery() throws Exception {
        MessengerService service = isolatedService();
        signedChallenges.clear();
        signedLoginRecovery = true;
        sessionFailures.set(1);
        try {
            var login = MessengerService.class.getDeclaredMethod("ensureSessionSync");
            login.setAccessible(true);
            check((boolean) login.invoke(service), "a signed login recovers after its response body was truncated");
            check(signedChallenges.size() == 2 && !signedChallenges.get(0).equals(signedChallenges.get(1)),
                    "the next login signs a new challenge instead of replaying the consumed proof");
        } finally {
            service.stop();
            signedLoginRecovery = false;
            sessionFailures.set(0);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonObject json = body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();
        String argument = json.has("targetUserId") ? json.get("targetUserId").getAsString()
                : json.has("requestId") ? json.get("requestId").getAsString() : "";
        lastBody = body;
        calls.add((method + " " + path + " " + argument).trim());
        if (method.equals("GET") && path.equals("/api/chat/events")) {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write("event: hello\ndata: {}\n\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
                closeStreams.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return;
        }
        if (gzipResponses && !"gzip".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("Accept-Encoding"))) {
            missingCompressionHeaders.incrementAndGet();
        }
        if (path.startsWith("/api/chat/conversations/") && path.endsWith("/read")) {
            reply(exchange, 200, "{\"sequence\":4}");
            return;
        }
        if (method.equals("GET") && path.equals("/api/chat/conversations/" + SAVED_GROUP_ID + "/messages")) {
            reply(exchange, 200, "{\"messages\":[" + savedMessage() + "]}");
            return;
        }
        if (method.equals("GET") && path.equals("/api/chat/conversations/" + JOINED_ID + "/messages")) {
            reply(exchange, 200, "{\"messages\":["
                    + "{\"id\":30,\"sequence\":3,\"senderId\":\"carol\",\"senderUsername\":\"Carol\",\"text\":\"База\","
                    + "\"createdAt\":1,\"attachment\":{\"type\":\"waypoint\",\"serverKey\":\"" + "a".repeat(64) + "\","
                    + "\"dimension\":\"minecraft:overworld\",\"x\":10,\"y\":64,\"z\":-5}},"
                    + "{\"id\":31,\"sequence\":4,\"senderId\":\"carol\",\"senderUsername\":\"Carol\",\"text\":\"?\","
                    + "\"createdAt\":2,\"attachment\":{\"type\":\"script\"}}]}");
            return;
        }
        switch (method + " " + path) {
            case "POST /api/chat/challenge" -> {
                if (signedLoginRecovery) {
                    reply(exchange, 200, "{\"challenge\":\"" + java.util.UUID.randomUUID() + "\"}");
                } else {
                    reply(exchange, 404, "{\"error\":\"not_found\"}");
                }
            }
            case "POST /api/chat/global/messages" -> {
                if (json.has("text") && "malformed acknowledgement".equals(json.get("text").getAsString())) {
                    reply(exchange, 201, "{}");
                } else if (json.has("text") && "network retry safety".equals(json.get("text").getAsString())
                        && transientMessageFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                    reply(exchange, 503, "{\"error\":\"temporarily_unavailable\"}");
                } else {
                    reply(exchange, 422, "{\"error\":\"message_rejected\",\"reason\":\"abusive_content\"}");
                }
            }
            case "POST /api/chat/session" -> {
                if (signedLoginRecovery) {
                    String challenge = json.getAsJsonObject("proof").get("challenge").getAsString();
                    if (signedChallenges.contains(challenge)) {
                        reply(exchange, 401, "{\"error\":\"invalid_identity_proof\"}");
                        return;
                    }
                    signedChallenges.add(challenge);
                    if (sessionFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                        exchange.sendResponseHeaders(201, 200);
                        exchange.getResponseBody().write('{');
                        exchange.close();
                        return;
                    }
                }
                if (sessionFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                    reply(exchange, 503, "{\"error\":\"temporarily_unavailable\"}");
                } else {
                    reply(exchange, 201, "{\"token\":\"t\",\"user\":{\"id\":\"me\",\"username\":\"Tester\"}}");
                }
            }
            case "GET /api/chat/bootstrap" -> reply(exchange, bootstrapStatus, bootstrapStatus == 200
                    ? ("history=none".equals(query)
                    ? "{\"friends\":[],\"requests\":[],\"outgoing\":[],\"blocked\":[],\"blockedBy\":[],"
                    + "\"conversations\":[],\"groups\":[" + group(SAVED_GROUP_ID, "Saved") + "],\"groupInvites\":[],"
                    + "\"historyIds\":[\"" + SAVED_GROUP_ID + "\"],\"messages\":{},\"global\":{\"messages\":[]}}"
                    : "{\"friends\":[],\"requests\":[],\"outgoing\":[],\"blocked\":[],\"blockedBy\":[],"
                    + "\"conversations\":[],\"groups\":[" + group(SAVED_GROUP_ID, "Saved") + "],\"groupInvites\":[],"
                    + "\"messages\":{\"" + SAVED_GROUP_ID + "\":[" + savedMessage() + "]},"
                    + "\"global\":{\"messages\":[" + savedMessage() + "]}}")
                    : "{\"error\":\"temporarily_unavailable\"}");
            case "GET /api/chat/groups" -> reply(exchange, 200,
                    "{\"groups\":[" + group(SAVED_GROUP_ID, "Saved") + "],\"invites\":[]}");
            case "GET /api/chat/global/messages" -> {
                if (historyFailures.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                    reply(exchange, 503, "{\"error\":\"temporarily_unavailable\"}");
                } else if (fullHistoryPages) {
                    int limit = queryNumber(query, "limit", 20);
                    int before = queryNumber(query, "before", 101);
                    int upper = Math.min(100, before - 1);
                    int lower = Math.max(1, upper - limit + 1);
                    StringBuilder pageBody = new StringBuilder("{\"messages\":[");
                    for (int id = lower; id <= upper; id++) {
                        if (id > lower) pageBody.append(',');
                        pageBody.append(historyMessage(id));
                    }
                    reply(exchange, 200, pageBody.append("]}").toString());
                } else {
                    reply(exchange, 200, "{\"messages\":[" + savedMessage() + "]}");
                }
            }
            case "GET /api/chat/friends/blocked" -> reply(exchange, 200, "{\"blocked\":[]}");
            case "GET /api/chat/conversations" -> reply(exchange, 200, "{\"conversations\":[]}");
            case "POST /api/chat/friends/requests" -> {
                switch (argument) {
                    case "bob" -> reply(exchange, 201, "{\"status\":\"created\"}");
                    case "friend" -> reply(exchange, 200, "{\"status\":\"already_friends\"}");
                    case "dave" -> reply(exchange, 200, "{\"status\":\"pending\"}");
                    case "spam" -> reply(exchange, 429, "{\"error\":\"friend_request_slow_down\",\"retryAfterSec\":30}");
                    default -> reply(exchange, 404, "{\"error\":\"friend_target_unavailable\"}");
                }
            }
            case "GET /api/chat/friends" -> {
                if (malformedFriendResponses.getAndUpdate(value -> Math.max(0, value - 1)) > 0) {
                    reply(exchange, 200, "{\"friends\":[{}");
                } else {
                    reply(exchange, 200,
                            "{\"friends\":[{\"id\":\"friend\",\"username\":\"Friend\",\"createdAt\":1,\"online\":false}]}");
                }
            }
            case "GET /api/chat/friends/requests" -> reply(exchange, 200,
                    "{\"requests\":[{\"id\":7,\"status\":\"pending\",\"createdAt\":1,"
                            + "\"requester\":{\"id\":\"carol\",\"username\":\"Carol\"},"
                            + "\"target\":{\"id\":\"me\",\"username\":\"Tester\"}}],"
                            + "\"outgoing\":[{\"id\":9,\"status\":\"pending\",\"createdAt\":1,"
                            + "\"requester\":{\"id\":\"me\",\"username\":\"Tester\"},"
                            + "\"target\":{\"id\":\"erin\",\"username\":\"Erin\"}}]}");
            case "POST /api/chat/friends/cancel" -> reply(exchange, 200, "{\"cancelled\":true}");
            case "POST /api/chat/groups" -> reply(exchange, 201, "{\"group\":" + group(GROUP_ID, "Squad") + ",\"invited\":[\"carol\"]}");
            case "POST /api/chat/groups/invites/accept" -> reply(exchange, 200, "{\"group\":" + group(JOINED_ID, "Raid") + "}");
            case "POST /api/chat/me/privacy" -> reply(exchange, 200, "{\"privacy\":{\"shareServer\":true}}");
            case "GET /api/chat/teammates" -> reply(exchange, 200, "{\"usernames\":[\"Bob\"]}");
            case "POST /api/chat/friends/accept" -> reply(exchange, 200,
                    "{\"friend\":{\"id\":\"carol\",\"username\":\"Carol\",\"createdAt\":1,\"online\":true}}");
            default -> reply(exchange, 404, "{\"error\":\"not_found\"}");
        }
    }

    private static volatile String lastBody = "";

    private static String savedMessage() {
        return "{\"id\":901,\"sequence\":1,\"senderId\":\"carol\",\"senderUsername\":\"Carol\","
                + "\"text\":\"Saved history\",\"createdAt\":1}";
    }

    private static String historyMessage(int id) {
        return "{\"id\":" + id + ",\"sequence\":" + id + ",\"senderId\":\"carol\","
                + "\"senderUsername\":\"Carol\",\"text\":\"History " + id + "\",\"createdAt\":" + id + "}";
    }

    private static int queryNumber(String query, String name, int fallback) {
        if (query == null) return fallback;
        for (String part : query.split("&")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && pair[0].equals(name)) {
                try {
                    return Integer.parseInt(pair[1]);
                } catch (NumberFormatException ignored) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static String group(String id, String name) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"ownerId\":\"me\",\"createdAt\":1,\"updatedAt\":1,"
                + "\"members\":[{\"id\":\"me\",\"username\":\"Tester\",\"role\":\"owner\",\"joinedAt\":1,\"online\":true,\"server\":null}]}";
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (gzipResponses) {
            ByteArrayOutputStream compressed = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
                gzip.write(bytes);
            }
            bytes = compressed.toByteArray();
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
        }
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static void waitFor(BooleanSupplier condition, String message) throws InterruptedException {
        waitFor(condition, message, 10_000L);
    }

    private static void waitFor(BooleanSupplier condition, String message, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("timed out: " + message);
            Thread.sleep(10L);
        }
        checks++;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
