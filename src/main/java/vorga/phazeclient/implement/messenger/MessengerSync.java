package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.Message;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerSession.Login;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;
import static vorga.phazeclient.implement.messenger.MessageStore.HISTORY_LIMIT;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.*;
import static vorga.phazeclient.implement.messenger.MessengerSession.parseError;

/** Snapshot reads on the single IO worker. Both journals start before the request so SSE edits survive. */
public final class MessengerSync {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final int HISTORY_PAGE_SIZE = 20;
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final Supplier<String> selectedConversation;
    private final Consumer<String> directRemoved;
    private final ChatRoster roster;
    private final MessageStore messages;
    private final MessengerPrivacy privacy;
    private final Supplier<ChatUser> currentUser;
    private final Consumer<String> status;

    public MessengerSync(MessengerSession session, ChatRoster roster, MessageStore messages,
                         MessengerPrivacy privacy, Supplier<ChatUser> currentUser, Consumer<String> status,
                         MessengerRequests requests, Supplier<String> selectedConversation, Consumer<String> directRemoved) {
        this.requests = requests;
        this.selectedConversation = selectedConversation;
        this.directRemoved = directRemoved;
        this.session = session;
        this.roster = roster;
        this.messages = messages;
        this.privacy = privacy;
        this.currentUser = currentUser;
        this.status = status;
    }

    public static String messagesPath(String conversationId) {
        return GLOBAL_CONVERSATION_ID.equals(conversationId) ? "/api/chat/global/messages"
                : "/api/chat/conversations/" + conversationId + "/messages";
    }

    private static boolean stateResponseOk(HttpResult result, String name) {
        if (result.status() == 200) return true;
        if (result.status() != 599) LOG.warn("Messenger {} unavailable: HTTP {}", name, result.status());
        return false;
    }

    static boolean refreshPart(String name, BooleanSupplier refresh) {
        try {
            return refresh.getAsBoolean();
        } catch (RuntimeException malformed) {
            LOG.warn("Messenger {} could not be parsed", name, malformed);
            return false;
        }
    }

    public enum Bootstrap { COMPLETE, RETRY, FALLBACK }

    // A subscription may be replaced without logging in again. Bind a complete HTTP pass,
    // including pagination and fallback, to the connection that requested it. Manual reads
    // and startup without SSE use only the login as their publication boundary.
    final class Read {
        private final Login login = session.generation();
        private final MessengerStream.Subscription subscription;

        private Read(MessengerStream.Subscription subscription) {
            this.subscription = subscription;
        }

        boolean current() {
            return !requests.isClosed() && !Thread.currentThread().isInterrupted() && session.current(login)
                    && (subscription == null || subscription.current());
        }

        private HttpResult get(String path) {
            return session.get(login, path);
        }

        boolean publish(Runnable mutation) {
            if (!current()) return false;
            return subscription == null ? session.publish(login, mutation) : subscription.publish(mutation);
        }
    }

    Read read(MessengerStream.Subscription source) { return new Read(source); }

    public Bootstrap bootstrap() {
        return bootstrap(read(null));
    }

    Bootstrap bootstrap(Read read) {
        if (!read.current()) return Bootstrap.RETRY;
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(true);
             MessageStore.Refresh refresh = messages.beginRefresh()) {
            HttpResult result = read.get("/api/chat/bootstrap?history=none");
            if (!read.current()) return Bootstrap.RETRY;
            if (result.status() == 404 || !stateResponseOk(result, "bootstrap")) return Bootstrap.FALLBACK;
            JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
            readFriends(root, snapshot);
            readRequests(root, snapshot);
            readBlocked(root, snapshot);
            Set<String> nextBlockedBy = new HashSet<>();
            for (JsonElement element : root.getAsJsonArray("blockedBy")) nextBlockedBy.add(element.getAsString());
            snapshot.blockedBy(nextBlockedBy);
            List<Conversation> nextConversations = readConversations(root, snapshot);
            List<Group> nextGroups = readGroups(root.getAsJsonArray("groups"), root.getAsJsonArray("groupInvites"), snapshot, currentUser.get());
            Set<String> activeIds = new HashSet<>();
            for (Conversation conversation : nextConversations) activeIds.add(conversation.id());
            for (Group group : nextGroups) activeIds.add(group.id());

            // Decode the entire response before publishing any of it. A late parse failure
            // must leave the old roster, privacy choice and all previously loaded histories intact.
            boolean paged = root.has("historyIds");
            Set<String> historyIds = new LinkedHashSet<>();
            Map<String, List<Message>> inline = new LinkedHashMap<>();
            if (paged) {
                for (JsonElement element : root.getAsJsonArray("historyIds")) {
                    if (!element.isJsonPrimitive() || element.getAsString().isBlank()) {
                        throw new IllegalArgumentException("Invalid messenger history id");
                    }
                    historyIds.add(element.getAsString());
                }
                historyIds.remove(GLOBAL_CONVERSATION_ID);
                activeIds.addAll(historyIds);
            } else {
                JsonObject history = root.getAsJsonObject("messages");
                for (Map.Entry<String, JsonElement> entry : history.entrySet()) {
                    inline.put(entry.getKey(), messageList(entry.getValue().getAsJsonArray()));
                }
                inline.put(GLOBAL_CONVERSATION_ID, messageList(root.getAsJsonObject("global").getAsJsonArray("messages")));
                activeIds.addAll(inline.keySet());
            }

            if (!read.current()) return Bootstrap.RETRY;
            if (!read.publish(() -> {
                privacy.acceptSnapshot(root);
                inline.forEach(refresh::install);
                snapshot.commitConversations().forEach(directRemoved);
                for (String id : inline.keySet()) reconcilePreview(id);
            })) return Bootstrap.RETRY;
            // Paged histories are separate responses. Publish the roster immediately, but do
            // not prune older conversations until every required page has loaded successfully.
            if (paged) {
                Map<String, History> pending = new LinkedHashMap<>();
                pending.put(GLOBAL_CONVERSATION_ID, new History());
                for (String id : historyIds) pending.put(id, new History());
                if (!loadPages(pending, refresh, read, activeIds)) return Bootstrap.RETRY;
            }
            if (!read.current()) return Bootstrap.RETRY;
            return read.publish(() -> refresh.retainConversations(activeIds))
                    ? Bootstrap.COMPLETE : Bootstrap.RETRY;
        } catch (RuntimeException malformed) {
            LOG.warn("Messenger bootstrap could not be parsed", malformed);
            return Bootstrap.FALLBACK;
        }
    }

    private void reconcilePreview(String id) {
        if (GLOBAL_CONVERSATION_ID.equals(id)) return;
        synchronized (messages) {
            roster.historyLoaded(id, messages.get(id));
        }
    }

    public boolean refreshFriends() { return refreshFriends(read(null)); }

    boolean refreshFriends(Read read) {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = read.get("/api/chat/friends");
            if (!stateResponseOk(result, "friends")) return false;
            readFriends(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            return read.publish(snapshot::commit);
        }
    }

    public boolean refreshRequests() { return refreshRequests(read(null)); }

    boolean refreshRequests(Read read) {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = read.get("/api/chat/friends/requests");
            if (!stateResponseOk(result, "requests")) return false;
            readRequests(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            return read.publish(snapshot::commit);
        }
    }

    public boolean refreshBlocked() { return refreshBlocked(read(null)); }

    boolean refreshBlocked(Read read) {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = read.get("/api/chat/friends/blocked");
            if (!stateResponseOk(result, "blocked users")) return false;
            readBlocked(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            return read.publish(snapshot::commit);
        }
    }

    public boolean refreshGroups() { return refreshGroups(read(null)); }

    boolean refreshGroups(Read read) {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = read.get("/api/chat/groups");
            if (result.status() == 404) return read.current();
            if (!stateResponseOk(result, "groups")) return false;
            JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
            if (!root.has("groups") || !root.has("invites")) return false;
            readGroups(root.getAsJsonArray("groups"), root.getAsJsonArray("invites"), snapshot, currentUser.get());
            return read.publish(snapshot::commit);
        }
    }

    public boolean refreshConversations() { return refreshConversations(read(null)); }

    boolean refreshConversations(Read read) {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = read.get("/api/chat/conversations");
            if (!stateResponseOk(result, "conversations")) {
                read.publish(() -> status.accept(parseError(result.body(), "Conversations unavailable")));
                return false;
            }
            readConversations(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            return read.publish(() -> snapshot.commitConversations().forEach(directRemoved));
        }
    }

    public boolean loadMessages(String conversationId) {
        return loadMessages(conversationId, read(null));
    }

    boolean loadMessages(String conversationId, Read read) {
        try (MessageStore.Refresh refresh = messages.beginRefresh()) {
            Map<String, History> pending = new LinkedHashMap<>();
            pending.put(conversationId, new History());
            return loadPages(pending, refresh, read, null);
        }
    }

    // Preserve the single SSE journal and partially collected pages across changes of focus.
    // A failed chat cannot erase a good history or block the remaining conversations.
    private boolean loadPages(Map<String, History> pending, MessageStore.Refresh refresh, Read read,
                              Set<String> activeIds) {
        Set<String> failed = new HashSet<>();
        while (!pending.isEmpty()) {
            if (!read.current()) return false;
            requests.dispatchSends();
            if (!read.current()) return false;
            String selected = selectedConversation.get();
            if (selected != null && !pending.containsKey(selected) && !failed.contains(selected)
                    && !messages.hasHistory(selected) && !refresh.isRemoved(selected)
                    && (activeIds == null || activeIds.contains(selected))) {
                pending.put(selected, new History());
            }
            String id = pending.containsKey(selected) ? selected : pending.keySet().iterator().next();
            if (refresh.isRemoved(id)) {
                pending.remove(id);
                continue;
            }
            History history = pending.get(id);
            try {
                HttpResult result = read.get(history.path(id));
                if (!read.current()) return false;
                if (refresh.isRemoved(id)) {
                    pending.remove(id);
                    continue;
                }
                if (!stateResponseOk(result, "history")) {
                    failed.add(id);
                } else {
                    if (history.more(result.body())) continue;
                    if (!read.current()) return false;
                    List<Message> page = new ArrayList<>(history.loaded.values());
                    if (!read.publish(() -> {
                        refresh.install(id, page);
                        reconcilePreview(id);
                    })) return false;
                }
            } catch (RuntimeException malformed) {
                LOG.warn("Messenger history could not be loaded", malformed);
                failed.add(id);
            }
            pending.remove(id);
        }
        return failed.isEmpty() && read.current();
    }

    private static final class History {
        private final TreeMap<Long, Message> loaded = new TreeMap<>();
        private long before = -1L;

        String path(String id) {
            String path = messagesPath(id) + "?limit=" + HISTORY_PAGE_SIZE;
            return before > 0L ? path + "&before=" + before : path;
        }

        boolean more(String body) {
            JsonArray page = JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("messages");
            List<Message> parsed = messageList(page);
            for (Message message : parsed) loaded.putIfAbsent(message.id(), message);
            if (parsed.isEmpty()) return false;
            long nextBefore = loaded.firstKey();
            if (before > 0L && nextBefore >= before) {
                throw new IllegalArgumentException("Messenger history cursor did not advance");
            }
            if (parsed.size() < HISTORY_PAGE_SIZE || loaded.size() >= HISTORY_LIMIT) return false;
            before = nextBefore;
            return true;
        }
    }
}
