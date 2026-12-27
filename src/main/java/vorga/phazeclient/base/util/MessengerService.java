package vorga.phazeclient.base.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.ChatRoster;
import vorga.phazeclient.implement.messenger.MessageStore;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.ReadReceipts;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.MessageStore.HISTORY_LIMIT;
import static vorga.phazeclient.implement.messenger.MessengerSession.parseError;

public final class MessengerService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final int HISTORY_PAGE_SIZE = 20;

    public static final String BLOCKED_BY_RECIPIENT = "blocked_by_recipient";
    public static final String RECIPIENT_BLOCKED = "recipient_blocked";
    public static final String MESSAGE_BLOCKED = "Message blocked: ";
    public static final String FRIEND_REQUEST_SELF = "friend_request_self";

    private static final class Holder {
        private static final MessengerService INSTANCE = new MessengerService();
    }

    public static MessengerService getInstance() {
        return Holder.INSTANCE;
    }

    public static final String ADMIN_USER_ID = "000000000000000000000000000000ad";

    public static boolean isAdmin(String userId) {
        return ADMIN_USER_ID.equals(userId);
    }

    public record Conversation(String id, String participantId, String username,
                               String lastText, long lastCreatedAt, int unreadCount) {}

    public record Friend(String id, String username, long createdAt) {}

    public record FriendRequest(long id, String requesterId, String requesterUsername,
                                String targetId, String targetUsername, String status,
                                long createdAt) {}

    public record ChatUser(String id, String username) {}

    public record ServerInfo(String name, String address) {}

    public record Attachment(String type, String serverKey, String dimension, int x, int y, int z, String configId,
                             String server, int color, int display, String realm) {
        public boolean isPoint() {
            return "waypoint".equals(type) || "death".equals(type);
        }
    }

    public record Message(long id, long sequence, String senderId, String senderUsername,
                          String text, Attachment attachment, long createdAt) {}

    public record GroupMember(String id, String username, String role) {
        public boolean isOwner() {
            return "owner".equals(role);
        }

        public boolean isAdmin() {
            return "admin".equals(role);
        }
    }

    public record Group(String id, String name, String ownerId, List<GroupMember> members,
                        String lastSender, String lastText, long lastCreatedAt, int unreadCount) {
        public GroupMember member(String userId) {
            for (GroupMember member : members) if (member.id().equals(userId)) return member;
            return null;
        }
    }

    public record GroupInvite(long id, String groupId, String groupName, String inviterId, String inviterUsername) {}

    public record Ping(String userId, String username, String label, String serverKey, String dimension,
                       int x, int y, int z, long expiresAt) {}

    public enum NoticeKind { MESSAGE, FRIEND_ONLINE, FRIEND_REQUEST, GROUP_INVITE, PING, MENTION, POINT }

    public record Notice(NoticeKind kind, String username, String text, String conversationId, Ping ping) {}

    private final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "phaze-messenger-io");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean requestsRefreshInFlight = new AtomicBoolean(false);
    private final AtomicBoolean teammatesInFlight = new AtomicBoolean(false);
    private final ChatRoster roster = new ChatRoster();
    private volatile Set<String> teammates = Set.of();
    private final MessageStore messages = new MessageStore();
    private final MessengerSession session;
    private final MessengerStream stream;
    private final ReadReceipts receipts = new ReadReceipts(io, this::sendReadReceipt);
    private final Set<Runnable> queuedCompletions = ConcurrentHashMap.newKeySet();
    private final CopyOnWriteArrayList<Ping> pings = new CopyOnWriteArrayList<>();
    private final Set<String> sentFriendRequests = ConcurrentHashMap.newKeySet();
    private final Set<String> friendRequestsInFlight = ConcurrentHashMap.newKeySet();

    private volatile boolean firstRefreshComplete;
    private ScheduledFuture<?> stateRetry;
    private long stateRetryDelayMs = 5_000L;
    private final Object privacyLock = new Object();
    private volatile boolean shareServer;
    private boolean confirmedShareServer;
    private long privacyVersion;
    private long settledPrivacyVersion;
    private volatile String status = "Offline";
    private volatile long statusChangedAt;
    private volatile String selectedConversation;
    private volatile ChatUser currentUser;
    private volatile Consumer<Notice> noticeListener;

    public static final String GLOBAL_CONVERSATION_ID = "00000000000000000000000000000001";
    private static final long PING_LIFETIME_MS = 10_000L;

    private MessengerService() {
        this(new MessengerHttp());
    }

    MessengerService(MessengerSession.Transport transport) {
        session = new MessengerSession(transport, this::setStatus, user -> currentUser = user);
        stream = new MessengerStream(session, this::setStatus, resync -> {
            receipts.retryPending();
            if (!io.isShutdown()) io.execute(() -> {
                boolean loaded = refreshState();
                if (!loaded && !resync && !io.isShutdown()) refreshState();
            });
        }, this::handleEvent);
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        // Subscribe first. A healthy launch needs one snapshot and has no gap before the event stream.
        stream.start();
        // A blocked or unsupported SSE endpoint must not prevent loading the HTTP state.
        io.schedule(() -> {
            if (!stream.isConnected() && !firstRefreshComplete) refreshState();
        }, 2L, TimeUnit.SECONDS);
    }

    public void setNoticeListener(Consumer<Notice> listener) {
        noticeListener = listener;
    }

    private void notice(NoticeKind kind, String username, String text, String conversationId) {
        notice(kind, username, text, conversationId, null);
    }

    private void notice(NoticeKind kind, String username, String text, String conversationId, Ping ping) {
        Consumer<Notice> listener = noticeListener;
        if (listener == null) return;
        try {
            listener.accept(new Notice(kind, username, text, conversationId, ping));
        } catch (RuntimeException failure) {
            LOG.debug("Messenger notice listener failed", failure);
        }
    }

    public String getStatus() {
        return status;
    }

    public long getStatusChangedAt() {
        return statusChangedAt;
    }

    private void setStatus(String next) {
        status = next;
        statusChangedAt = System.currentTimeMillis();
    }

    public boolean isConnected() {
        return firstRefreshComplete && stream.isConnected();
    }

    public void clearError() {
        if (session.active()) setStatus("Online");
    }

    public void reportBlocked(String code) {
        setStatus(code);
    }

    public List<Conversation> getConversations() {
        return roster.conversations();
    }

    public List<Friend> getFriends() {
        List<Friend> sorted = new ArrayList<>(roster.friends());
        sorted.sort(Comparator.comparing((Friend friend) -> !isUserOnline(friend.id())));
        return Collections.unmodifiableList(sorted);
    }

    public List<FriendRequest> getRequests() {
        return roster.incoming();
    }

    public List<FriendRequest> getOutgoingRequests() {
        return roster.outgoing();
    }

    public List<Group> getGroups() {
        return roster.groups();
    }

    public Group getGroup(String groupId) {
        if (groupId == null) return null;
        for (Group group : roster.groups()) if (group.id().equals(groupId)) return group;
        return null;
    }

    public List<GroupInvite> getGroupInvites() {
        return roster.invites();
    }

    public int getDirectUnread() {
        int total = 0;
        for (Conversation conversation : roster.conversations()) total += conversation.unreadCount();
        return total;
    }

    public int getGroupUnread() {
        int total = 0;
        for (Group group : roster.groups()) total += group.unreadCount();
        return total;
    }

    public void refreshRequestsAsync() {
        if (!requestsRefreshInFlight.compareAndSet(false, true)) return;
        io.execute(() -> {
            try {
                if (ensureSessionSync()) refreshRequests();
            } finally {
                requestsRefreshInFlight.set(false);
            }
        });
    }

    public List<Friend> getBlocked() {
        return roster.blocked();
    }

    public boolean isBlockedBy(String userId) {
        return userId != null && roster.blockedBy().contains(userId);
    }

    public boolean isBlocked(String userId) {
        if (userId == null) return false;
        for (Friend user : roster.blocked()) if (user.id().equals(userId)) return true;
        return false;
    }

    public boolean isFriend(String userId) {
        if (userId == null) return false;
        for (Friend friend : roster.friends()) if (friend.id().equals(userId)) return true;
        return false;
    }

    public ChatUser getCurrentUser() {
        return currentUser;
    }

    public int getOnlineCount() {
        return RemoteRulesService.getInstance().getOnlineCount();
    }

    public boolean isUserOnline(String userId) {
        if (userId == null || userId.isBlank()) return false;
        if (currentUser != null && userId.equals(currentUser.id())) return stream.isConnected();
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && info.online();
    }

    public ServerInfo getServer(String userId) {
        if (userId == null || userId.isBlank()) return null;
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && (isSelf(userId) ? stream.isConnected() : info.online()) ? info.server() : null;
    }

    public boolean isSharingServer() {
        return shareServer;
    }

    public List<Message> getMessages(String conversationId) {
        return messages.get(conversationId);
    }

    public List<Message> getGlobalMessages() {
        return messages.get(GLOBAL_CONVERSATION_ID);
    }

    public Set<String> getTeammates() {
        return teammates;
    }

    public List<Ping> getActivePings() {
        long now = System.currentTimeMillis();
        pings.removeIf(ping -> now > ping.expiresAt());
        return pings;
    }

    public void sendGlobal(String text) {
        sendGlobal(text, null);
    }

    public void sendGlobal(String text, Consumer<Boolean> completion) {
        sendWithAttachment(GLOBAL_CONVERSATION_ID, text, null, completion);
    }

    public String getSelectedConversation() {
        return selectedConversation;
    }

    public void selectConversation(String conversationId) {
        selectedConversation = conversationId;
        if (conversationId == null) return;
        if (!messages.hasHistory(conversationId)) {
            io.execute(() -> {
                if (!messages.hasHistory(conversationId) && (!ensureSessionSync() || !loadMessages(conversationId))) return;
                if (conversationId.equals(selectedConversation)) markRead(conversationId);
            });
        } else {
            markRead(conversationId);
        }
    }

    public void markRead(String conversationId) {
        if (conversationId == null || GLOBAL_CONVERSATION_ID.equals(conversationId)) return;
        List<Message> list = getMessages(conversationId);
        long last = list.isEmpty() ? 0L : list.get(list.size() - 1).sequence();
        roster.clearUnread(conversationId);
        receipts.mark(conversationId, last);
    }

    private boolean sendReadReceipt(String conversationId, long sequence) {
        if (!ensureSessionSync()) return false;
        JsonObject body = new JsonObject();
        body.addProperty("sequence", sequence);
        HttpResult result = session.request("POST", "/api/chat/conversations/" + conversationId + "/read", body.toString());
        return result.status() == 200 || result.status() == 204;
    }

    public void send(String conversationId, String text) {
        send(conversationId, text, null);
    }

    public void send(String conversationId, String text, Consumer<Boolean> completion) {
        sendWithAttachment(conversationId, text, null, completion);
    }

    public void sendWithAttachment(String conversationId, String text, JsonObject attachment, Consumer<Boolean> completion) {
        if (conversationId == null || conversationId.isBlank() || text == null || text.isBlank()) {
            complete(completion, false);
            return;
        }
        boolean global = GLOBAL_CONVERSATION_ID.equals(conversationId);
        submit("Send failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("clientMessageId", UUID.randomUUID().toString());
            body.addProperty("text", text.strip());
            if (attachment != null) body.add("attachment", attachment);
            HttpResult result = session.request("POST", messagesPath(conversationId), body.toString());
            if (result.status() != 201 && result.status() != 200) {
                setStatus(result.status() == 401 ? "Session expired" : parseError(result.body(), "Send failed"));
                return false;
            }
            JsonObject message = acknowledgedMessage(result);
            if (global) acceptGlobalMessage(message);
            else acceptMessage(conversationId, message);
            setStatus("Online");
            return true;
        });
    }

    private static String messagesPath(String conversationId) {
        return GLOBAL_CONVERSATION_ID.equals(conversationId) ? "/api/chat/global/messages"
                : "/api/chat/conversations/" + conversationId + "/messages";
    }

    private static JsonObject acknowledgedMessage(HttpResult result) {
        JsonObject message = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonObject("message");
        if (message == null || !message.has("id")) throw new IllegalStateException("Missing acknowledged message");
        return message;
    }

    public void editPoint(String conversationId, long messageId, String text, JsonObject attachment, Consumer<Boolean> completion) {
        if (conversationId == null || conversationId.isBlank() || messageId <= 0L || attachment == null
                || text == null || text.isBlank()) {
            complete(completion, false);
            return;
        }
        submit("Edit failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("text", text.strip());
            body.add("attachment", attachment);
            HttpResult result = session.request("POST", messagesPath(conversationId) + "/" + messageId + "/point", body.toString());
            if (result.status() != 200) {
                setStatus(parseError(result.body(), "Edit failed"));
                return false;
            }
            replaceMessage(conversationId, acknowledgedMessage(result));
            return true;
        });
    }

    public void deletePoint(String conversationId, long messageId, Consumer<Boolean> completion) {
        if (conversationId == null || conversationId.isBlank() || messageId <= 0L) {
            complete(completion, false);
            return;
        }
        submit("Delete failed", completion, () -> {
            HttpResult result = session.request("POST", messagesPath(conversationId) + "/" + messageId + "/delete", "{}");
            if (result.status() != 200) {
                setStatus(parseError(result.body(), "Delete failed"));
                return false;
            }
            removeMessage(conversationId, messageId);
            return true;
        });
    }

    private void submit(String error, Consumer<Boolean> completion, BooleanSupplier task) {
        submit(error, completion, false, task::getAsBoolean);
    }

    private <T> void submit(String error, Consumer<T> completion, T failed, Supplier<T> task) {
        Runnable cancel = () -> complete(completion, failed);
        queuedCompletions.add(cancel);
        try {
            io.execute(() -> {
                if (!queuedCompletions.remove(cancel)) return;
                T result = failed;
                try {
                    if (ensureSessionSync()) result = task.get();
                } catch (RuntimeException malformed) {
                    LOG.warn("Messenger {}", error, malformed);
                    setStatus(error);
                }
                complete(completion, result);
            });
        } catch (RejectedExecutionException stopped) {
            if (queuedCompletions.remove(cancel)) cancel.run();
        }
    }

    private static <T> void complete(Consumer<T> completion, T result) {
        if (completion == null) return;
        try {
            completion.accept(result);
        } catch (RuntimeException failure) {
            LOG.warn("Messenger completion failed", failure);
        }
    }

    public record SharedPoint(String conversationId, Message message) {}

    public int messagesVersion() {
        return messages.version();
    }

    public List<SharedPoint> sharedPoints() {
        return messages.sharedPoints();
    }

    public boolean mentionsMe(String text) {
        ChatUser me = currentUser;
        if (text == null || me == null || me.username() == null || me.username().isEmpty()) return false;
        String name = me.username();
        int from = 0;
        while (true) {
            int at = text.indexOf('@', from);
            if (at < 0) return false;
            int end = at + 1 + name.length();
            boolean before = at == 0 || !isNameChar(text.charAt(at - 1));
            boolean after = end >= text.length() || !isNameChar(text.charAt(end));
            if (before && end <= text.length() && after && text.regionMatches(true, at + 1, name, 0, name.length())) return true;
            from = at + 1;
        }
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    private void replaceMessage(String conversationId, JsonObject message) {
        if (message == null || !message.has("id")) return;
        messages.edit(conversationId, messageOf(message));
    }

    private void removeMessage(String conversationId, long messageId) {
        messages.delete(conversationId, messageId);
    }

    public void addFriendByUsername(String username) {
        addFriendByUsername(username, null);
    }

    public void addFriendByUsername(String username, Consumer<Boolean> completion) {
        if (username == null || username.isBlank()) {
            complete(completion, false);
            return;
        }
        submit("Friend request failed", completion, () -> {
            HttpResult lookup = session.request("GET", "/api/chat/users/lookup?username="
                    + java.net.URLEncoder.encode(username.trim(), StandardCharsets.UTF_8), null);
            if (lookup.status() != 200) {
                setStatus(parseError(lookup.body(), "Player not found"));
                return false;
            }
            JsonObject user = JsonParser.parseString(lookup.body()).getAsJsonObject().getAsJsonObject("user");
            boolean success = requestFriendSync(user.get("id").getAsString());
            if (success && !isFriend(user.get("id").getAsString())) refreshRequests();
            return success;
        });
    }

    public void sendFriendRequest(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank() || !friendRequestsInFlight.add(userId)) {
            complete(completion, false);
            return;
        }
        submit("Friend request failed", success -> {
            friendRequestsInFlight.remove(userId);
            complete(completion, success);
        }, () -> requestFriendSync(userId));
    }

    public boolean hasSentFriendRequest(String userId) {
        if (userId == null) return false;
        if (sentFriendRequests.contains(userId)) return true;
        for (FriendRequest request : roster.outgoing()) if (request.targetId().equals(userId)) return true;
        return false;
    }

    public boolean isSelf(String userId) {
        ChatUser me = currentUser;
        return userId != null && me != null && userId.equals(me.id());
    }

    private boolean requestFriendSync(String userId) {
        if (isSelf(userId)) {
            setStatus(FRIEND_REQUEST_SELF);
            return false;
        }
        for (FriendRequest incoming : roster.incoming()) {
            if (incoming.requesterId().equals(userId)) return acceptFriendRequestSync(incoming.id());
        }
        if (sentFriendRequests.contains(userId)) {
            setStatus("Friend request pending");
            return true;
        }
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        HttpResult result = session.request("POST", "/api/chat/friends/requests", body.toString());
        if (result.status() == 401) {
            if (!ensureSessionSync()) return false;
            result = session.request("POST", "/api/chat/friends/requests", body.toString());
        }
        if (result.status() != 201 && result.status() != 200) {
            setStatus(parseError(result.body(), "Friend request failed"));
            return false;
        }
        String outcome = stringField(result.body(), "status");
        if ("already_friends".equals(outcome)) {
            refreshFriends();
            setStatus("Friend added");
        } else {
            sentFriendRequests.add(userId);
            setStatus("pending".equals(outcome) ? "Friend request pending" : "Friend request sent");
        }
        return true;
    }

    public void cancelFriendRequest(long requestId, Consumer<Boolean> completion) {
        io.execute(() -> {
            if (!ensureSessionSync()) {
                if (completion != null) completion.accept(false);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("requestId", requestId);
            HttpResult result = session.request("POST", "/api/chat/friends/cancel", body.toString());
            boolean success = result.status() == 200;
            if (success) removeRequestLocally(requestId);
            else setStatus(parseError(result.body(), "Request failed"));
            if (completion != null) completion.accept(success);
        });
    }

    /** Resolve the direct conversation. Only its still-visible UI may select it and mark it read. */
    public void openConversation(String participantId, Consumer<String> completion) {
        if (participantId == null || participantId.isBlank()) {
            complete(completion, null);
            return;
        }
        submit("Conversation unavailable", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("participantId", participantId);
            HttpResult result = session.request("POST", "/api/chat/conversations", body.toString());
            if (result.status() != 201 && result.status() != 200) {
                setStatus(parseError(result.body(), "Conversation unavailable"));
                return null;
            }
            String id = JsonParser.parseString(result.body()).getAsJsonObject().get("conversationId").getAsString();
            Conversation chat = findConversation(id);
            if (chat == null && refreshConversations()) chat = findConversation(id);
            if (chat == null || !participantId.equals(chat.participantId())) {
                setStatus("Conversation unavailable");
                return null;
            }
            return id;
        });
    }

    public void blockUser(String userId) {
        if (userId == null || userId.isBlank()) return;
        io.execute(() -> {
            if (!ensureSessionSync()) return;
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            HttpResult result = session.request("POST", "/api/chat/friends/block", body.toString());
            if (result.status() == 200) {
                setStatus("User blocked");
                roster.removeFriend(userId);
                refreshBlocked();
            } else {
                setStatus(parseError(result.body(), "Block failed"));
            }
        });
    }

    public void unblockUser(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank()) return;
        io.execute(() -> {
            if (!ensureSessionSync()) {
                if (completion != null) completion.accept(false);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            HttpResult result = session.request("POST", "/api/chat/friends/unblock", body.toString());
            boolean success = result.status() == 200;
            setStatus(success ? "User unblocked" : parseError(result.body(), "Unblock failed"));
            if (success) {
                roster.unblock(userId);
            }
            if (completion != null) completion.accept(success);
        });
    }

    public void acceptFriendRequest(long requestId) {
        io.execute(() -> {
            if (ensureSessionSync()) acceptFriendRequestSync(requestId);
        });
    }

    private boolean acceptFriendRequestSync(long requestId) {
        JsonObject body = new JsonObject();
        body.addProperty("requestId", requestId);
        HttpResult result = session.request("POST", "/api/chat/friends/accept", body.toString());
        if (result.status() != 200) {
            setStatus(parseError(result.body(), "Request failed"));
            return false;
        }
        setStatus("Friend added");
        JsonObject friend = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonObject("friend");
        if (friend != null) addFriendLocally(friendOf(friend), onlineOf(friend));
        removeRequestLocally(requestId);
        return true;
    }

    public void declineFriendRequest(long requestId, Consumer<Boolean> completion) {
        io.execute(() -> {
            if (!ensureSessionSync()) {
                if (completion != null) completion.accept(false);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("requestId", requestId);
            HttpResult result = session.request("POST", "/api/chat/friends/decline", body.toString());
            boolean success = result.status() == 200;
            setStatus(success ? "Friend request declined" : parseError(result.body(), "Request failed"));
            if (success) removeRequestLocally(requestId);
            if (completion != null) completion.accept(success);
        });
    }

    public void removeFriend(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank()) {
            complete(completion, false);
            return;
        }
        submit("Remove friend failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            HttpResult result = session.request("POST", "/api/chat/friends/remove", body.toString());
            boolean success = result.status() == 200;
            setStatus(success ? "Friend removed" : parseError(result.body(), "Remove friend failed"));
            if (success) {
                roster.removeFriend(userId);
                refreshStatePart("conversations", this::refreshConversations);
            }
            return success;
        });
    }

    public void createGroup(String name, Collection<String> inviteIds, Consumer<String> completion) {
        submit("Group failed", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("name", name == null ? "" : name.trim());
            JsonArray invites = new JsonArray();
            for (String id : inviteIds) invites.add(id);
            body.add("inviteUserIds", invites);
            Group group = acknowledgedGroup(session.request("POST", "/api/chat/groups", body.toString()), 201);
            if (group == null) return null;
            roster.upsertGroup(group, Map.of());
            return group.id();
        });
    }

    private Group acknowledgedGroup(HttpResult result, int expected) {
        if (result.status() != expected) {
            groupFailure(result);
            return null;
        }
        try {
            JsonElement row = JsonParser.parseString(result.body()).getAsJsonObject().get("group");
            Group parsed = groupOf(row, false, null);
            setStatus("Online");
            return parsed;
        } catch (RuntimeException malformed) {
            reconcileGroups();
            throw malformed;
        }
    }

    private void groupFailure(HttpResult result) {
        setStatus(parseError(result.body(), "Group failed"));
        if (result.status() >= 500 || result.status() == 408) reconcileGroups();
    }

    // The server may already have acted. Re-read membership and invitations without repeating the POST.
    private void reconcileGroups() {
        if (!io.isShutdown()) io.execute(() -> refreshStatePart("groups", this::refreshGroups));
    }

    public void renameGroup(String groupId, String name, Consumer<Boolean> completion) {
        JsonObject body = new JsonObject();
        body.addProperty("name", name == null ? "" : name.trim());
        groupAction(groupId, "rename", body, completion);
    }

    public void inviteToGroup(String groupId, String userId, Consumer<Boolean> completion) {
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        groupAction(groupId, "invite", body, completion);
    }

    public void kickFromGroup(String groupId, String userId, Consumer<Boolean> completion) {
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        groupAction(groupId, "kick", body, completion);
    }

    public void setGroupRole(String groupId, String userId, String role, Consumer<Boolean> completion) {
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        body.addProperty("role", role);
        groupAction(groupId, "role", body, completion);
    }

    public void leaveGroup(String groupId, Consumer<Boolean> completion) {
        groupAction(groupId, "leave", new JsonObject(), success -> {
            if (success) removeGroupLocally(groupId);
            if (completion != null) completion.accept(success);
        });
    }

    public void deleteGroup(String groupId, Consumer<Boolean> completion) {
        groupAction(groupId, "delete", new JsonObject(), success -> {
            if (success) removeGroupLocally(groupId);
            if (completion != null) completion.accept(success);
        });
    }

    private void groupAction(String groupId, String action, JsonObject body, Consumer<Boolean> completion) {
        if (groupId == null || !groupId.matches("[0-9a-f]{32}")) {
            if (completion != null) completion.accept(false);
            return;
        }
        submit("Group failed", completion, () -> {
            HttpResult result = session.request("POST", "/api/chat/groups/" + groupId + "/" + action, body.toString());
            boolean success = result.status() == 200 || result.status() == 201;
            if (success) setStatus("Online");
            else groupFailure(result);
            return success;
        });
    }

    public void acceptGroupInvite(long inviteId, Consumer<String> completion) {
        submit("Group failed", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("inviteId", inviteId);
            Group group = acknowledgedGroup(session.request("POST", "/api/chat/groups/invites/accept", body.toString()), 200);
            if (group == null) return null;
            roster.upsertGroup(group, Map.of());
            roster.removeInvite(inviteId);
            loadMessages(group.id());
            return group.id();
        });
    }

    public void declineGroupInvite(long inviteId, Consumer<Boolean> completion) {
        submit("Group failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("inviteId", inviteId);
            HttpResult result = session.request("POST", "/api/chat/groups/invites/decline", body.toString());
            if (result.status() != 200) {
                groupFailure(result);
                return false;
            }
            roster.removeInvite(inviteId);
            return true;
        });
    }

    public void setShareServer(boolean share, Consumer<Boolean> completion) {
        synchronized (privacyLock) {
            long version = ++privacyVersion;
            shareServer = share;
            // Enqueue in tap order. The IO worker serializes acknowledgements and bootstrap reads.
            submit("Privacy update failed", (Boolean acknowledged) -> {
                synchronized (privacyLock) {
                    if (version > settledPrivacyVersion) {
                        settledPrivacyVersion = version;
                        if (acknowledged != null) confirmedShareServer = acknowledged;
                        if (version == privacyVersion) shareServer = confirmedShareServer;
                    }
                }
                complete(completion, acknowledged != null && acknowledged == share);
            }, null, () -> savePrivacy(share, version));
        }
    }

    private Boolean savePrivacy(boolean share, long version) {
        JsonObject body = new JsonObject();
        body.addProperty("shareServer", share);
        HttpResult result = session.request("POST", "/api/chat/me/privacy", body.toString());
        Boolean saved = privacyValue(result);
        if (saved == null && (result.status() == 200 || result.status() == 408 || result.status() >= 500)
                && !io.isShutdown()) {
            io.execute(() -> {
                synchronized (privacyLock) {
                    if (privacyVersion != version) return;
                }
                HttpResult snapshot = session.request("GET", "/api/chat/bootstrap?history=none", null);
                acceptPrivacySnapshot(privacyValue(snapshot));
            });
        }
        return saved;
    }

    private static Boolean privacyValue(HttpResult result) {
        if (result.status() != 200) return null;
        try {
            return privacyValue(JsonParser.parseString(result.body()).getAsJsonObject());
        } catch (RuntimeException malformed) {
            LOG.debug("Messenger privacy response could not be parsed", malformed);
            return null;
        }
    }

    private static Boolean privacyValue(JsonObject root) {
        JsonElement privacy = root.get("privacy");
        if (privacy == null || !privacy.isJsonObject()) return null;
        JsonElement value = privacy.getAsJsonObject().get("shareServer");
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return null;
        return value.getAsBoolean();
    }

    private void acceptPrivacySnapshot(Boolean saved) {
        if (saved == null) return;
        synchronized (privacyLock) {
            confirmedShareServer = saved;
            if (privacyVersion == settledPrivacyVersion) shareServer = saved;
        }
    }

    public void refreshTeammatesAsync() {
        if (roster.groups().isEmpty()) {
            teammates = Set.of();
            return;
        }
        if (!teammatesInFlight.compareAndSet(false, true)) return;
        io.execute(() -> {
            try {
                if (!ensureSessionSync()) return;
                HttpResult result = session.request("GET", "/api/chat/teammates", null);
                if (result.status() != 200) return;
                Set<String> next = new HashSet<>();
                for (JsonElement element : JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("usernames")) {
                    next.add(element.getAsString().toLowerCase(java.util.Locale.ROOT));
                }
                teammates = Set.copyOf(next);
            } catch (RuntimeException malformed) {
                LOG.debug("Teammates response could not be parsed", malformed);
            } finally {
                teammatesInFlight.set(false);
            }
        });
    }

    public void clearTeammates() {
        teammates = Set.of();
    }

    public void sendPing(String serverKey, String dimension, int x, int y, int z) {
        if (roster.groups().isEmpty()) return;
        io.execute(() -> {
            if (!ensureSessionSync()) return;
            JsonObject body = new JsonObject();
            body.addProperty("serverKey", serverKey);
            body.addProperty("dimension", dimension);
            body.addProperty("x", x);
            body.addProperty("y", y);
            body.addProperty("z", z);
            session.request("POST", "/api/chat/ping", body.toString());
        });
    }

    public void stop() {
        stream.close();
        io.shutdownNow();
        // shutdownNow discards queued callbacks, including the one that releases a pending form.
        for (Runnable cancel : queuedCompletions) {
            if (queuedCompletions.remove(cancel)) cancel.run();
        }
    }

    private boolean refreshState() {
        if (stateRetry != null) {
            stateRetry.cancel(false);
            stateRetry = null;
        }
        boolean loaded = false;
        try {
            if (ensureSessionSync()) {
                loaded = bootstrap();
                if (!loaded) {
                    loaded = refreshStatePart("friends", this::refreshFriends);
                    loaded &= refreshStatePart("requests", this::refreshRequests);
                    loaded &= refreshStatePart("blocked users", this::refreshBlocked);
                    loaded &= refreshStatePart("conversations", this::refreshConversations);
                    loaded &= refreshStatePart("groups", this::refreshGroups);
                    loaded &= refreshStatePart("global history", this::loadGlobalMessages);
                }
            }
        } catch (RuntimeException failure) {
            LOG.warn("Messenger state could not be loaded", failure);
        }
        firstRefreshComplete = true;
        if (loaded) {
            stateRetryDelayMs = 5_000L;
        } else if (!io.isShutdown()) {
            long delay = stateRetryDelayMs;
            stateRetryDelayMs = Math.min(300_000L, delay * 2L);
            stateRetry = io.schedule(this::refreshState, delay, TimeUnit.MILLISECONDS);
        }
        try {
            preloadAvatars();
        } catch (RuntimeException failure) {
            LOG.debug("Messenger avatars could not be preloaded", failure);
        }
        return loaded;
    }

    private boolean refreshStatePart(String name, BooleanSupplier refresh) {
        try {
            return refresh.getAsBoolean();
        } catch (RuntimeException malformed) {
            LOG.warn("Messenger {} could not be parsed", name, malformed);
            return false;
        }
    }

    private boolean stateResponseOk(HttpResult result, String name) {
        if (result.status() == 200) return true;
        if (result.status() != 599) LOG.warn("Messenger {} unavailable: HTTP {}", name, result.status());
        return false;
    }

    boolean bootstrap() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(true);
             MessageStore.Refresh refresh = messages.beginRefresh()) {
            HttpResult result = session.request("GET", "/api/chat/bootstrap?history=none", null);
            if (result.status() == 404 || !stateResponseOk(result, "bootstrap")) return false;
            JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
            readFriends(root, snapshot);
            readRequests(root, snapshot);
            readBlocked(root, snapshot);
            Set<String> nextBlockedBy = new HashSet<>();
            for (JsonElement element : root.getAsJsonArray("blockedBy")) nextBlockedBy.add(element.getAsString());
            snapshot.blockedBy(nextBlockedBy);
            List<Conversation> nextConversations = readConversations(root, snapshot);
            List<Group> nextGroups = readGroups(root.getAsJsonArray("groups"), root.getAsJsonArray("groupInvites"), snapshot);
            boolean pagedHistory = root.has("historyIds");
            Set<String> activeIds = new HashSet<>();
            for (Conversation conversation : nextConversations) activeIds.add(conversation.id());
            for (Group group : nextGroups) activeIds.add(group.id());
            if (!pagedHistory) {
                JsonObject history = root.getAsJsonObject("messages");
                for (Map.Entry<String, JsonElement> entry : history.entrySet()) {
                    activeIds.add(entry.getKey());
                    refresh.install(entry.getKey(), messageList(entry.getValue().getAsJsonArray()));
                }
                JsonObject global = root.getAsJsonObject("global");
                refresh.install(GLOBAL_CONVERSATION_ID, messageList(global.getAsJsonArray("messages")));
            }

            acceptPrivacySnapshot(privacyValue(root));
            snapshot.commit();
            if (pagedHistory) {
                if (!loadMessages(GLOBAL_CONVERSATION_ID, refresh)) return false;
                Set<String> historyIds = new java.util.LinkedHashSet<>();
                for (JsonElement element : root.getAsJsonArray("historyIds")) {
                    if (element.isJsonPrimitive()) historyIds.add(element.getAsString());
                }
                for (String conversationId : historyIds) {
                    activeIds.add(conversationId);
                    if (!loadMessages(conversationId, refresh)) return false;
                }
            }
            refresh.retainConversations(activeIds);
            setStatus("Online");
            String selected = selectedConversation;
            if (selected != null) markRead(selected);
            return true;
        } catch (RuntimeException malformed) {
            LOG.warn("Messenger bootstrap could not be parsed", malformed);
            return false;
        }
    }

    private void preloadAvatars() {
        Set<String> usernames = new HashSet<>();
        if (currentUser != null) usernames.add(currentUser.username());
        roster.friends().forEach(friend -> usernames.add(friend.username()));
        roster.blocked().forEach(friend -> usernames.add(friend.username()));
        roster.conversations().forEach(conversation -> usernames.add(conversation.username()));
        roster.groups().forEach(group -> group.members().forEach(member -> usernames.add(member.username())));
        roster.incoming().forEach(request -> usernames.add(request.requesterUsername()));
        roster.outgoing().forEach(request -> usernames.add(request.targetUsername()));
        getGlobalMessages().forEach(message -> usernames.add(message.senderUsername()));
        SkinAvatarService.getInstance().preload(usernames);
    }

    private void readFriends(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Friend> next = new ArrayList<>();
        Map<String, ChatRoster.Presence> players = new HashMap<>();
        for (JsonElement element : root.getAsJsonArray("friends")) {
            JsonObject row = element.getAsJsonObject();
            Friend friend = friendOf(row);
            next.add(friend);
            players.put(friend.id(), new ChatRoster.Presence(onlineOf(row), serverOf(row)));
        }
        snapshot.friends(next);
        snapshot.presence(players);
    }

    private static List<FriendRequest> pendingRequests(JsonArray rows) {
        List<FriendRequest> next = new ArrayList<>();
        for (JsonElement element : rows) {
            FriendRequest request = requestOf(element.getAsJsonObject());
            if (request != null) next.add(request);
        }
        return next;
    }

    private void readRequests(JsonObject root, ChatRoster.Refresh snapshot) {
        snapshot.requests(pendingRequests(root.getAsJsonArray("requests")),
                root.has("outgoing") ? pendingRequests(root.getAsJsonArray("outgoing")) : null);
    }

    private void readBlocked(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Friend> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("blocked")) next.add(friendOf(element.getAsJsonObject()));
        snapshot.blocked(next);
    }

    private static long lastMessageId(JsonObject row) {
        JsonElement last = row.get("lastMessage");
        if (last == null || !last.isJsonObject()) return 0L;
        JsonElement id = last.getAsJsonObject().get("id");
        return id == null || id.isJsonNull() ? 0L : id.getAsLong();
    }

    private List<Conversation> readConversations(JsonObject root, ChatRoster.Refresh snapshot) {
        List<Conversation> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("conversations")) {
            JsonObject row = element.getAsJsonObject();
            Conversation chat = conversationOf(row);
            next.add(chat);
            snapshot.lastMessageId(chat.id(), lastMessageId(row));
        }
        snapshot.conversations(next);
        return next;
    }

    private List<Group> readGroups(JsonArray rows, JsonArray invites, ChatRoster.Refresh snapshot) {
        List<Group> next = new ArrayList<>();
        Map<String, ChatRoster.MemberPresence> players = new HashMap<>();
        if (rows != null) {
            for (JsonElement element : rows) {
                JsonObject row = element.getAsJsonObject();
                Group group = groupOf(row, true, players);
                next.add(group);
                snapshot.lastMessageId(group.id(), lastMessageId(row));
            }
        }
        List<GroupInvite> nextInvites = new ArrayList<>();
        if (invites != null) {
            for (JsonElement element : invites) nextInvites.add(inviteOf(element.getAsJsonObject()));
        }
        snapshot.members(players);
        snapshot.groups(next, nextInvites);
        return next;
    }

    private boolean refreshFriends() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = session.request("GET", "/api/chat/friends", null);
            if (!stateResponseOk(result, "friends")) return false;
            readFriends(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            snapshot.commit();
            return true;
        }
    }

    private boolean refreshRequests() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = session.request("GET", "/api/chat/friends/requests", null);
            if (!stateResponseOk(result, "requests")) return false;
            readRequests(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            snapshot.commit();
        }
        List<String> names = new ArrayList<>();
        roster.incoming().forEach(request -> names.add(request.requesterUsername()));
        roster.outgoing().forEach(request -> names.add(request.targetUsername()));
        SkinAvatarService.getInstance().preload(names);
        return true;
    }

    private boolean refreshBlocked() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = session.request("GET", "/api/chat/friends/blocked", null);
            if (!stateResponseOk(result, "blocked users")) return false;
            readBlocked(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            snapshot.commit();
            return true;
        }
    }

    private boolean refreshGroups() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = session.request("GET", "/api/chat/groups", null);
            if (result.status() == 404) return true;
            if (!stateResponseOk(result, "groups")) return false;
            JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
            if (!root.has("groups") || !root.has("invites")) return false;
            readGroups(root.getAsJsonArray("groups"), root.getAsJsonArray("invites"), snapshot);
            snapshot.commit();
            return true;
        }
    }

    private boolean loadGlobalMessages() {
        return loadMessages(GLOBAL_CONVERSATION_ID);
    }

    private boolean ensureSessionSync() {
        return session.ensure();
    }

    private boolean refreshConversations() {
        try (ChatRoster.Refresh snapshot = roster.beginRefresh(false)) {
            HttpResult result = session.request("GET", "/api/chat/conversations", null);
            if (!stateResponseOk(result, "conversations")) {
                setStatus(parseError(result.body(), "Conversations unavailable"));
                return false;
            }
            readConversations(JsonParser.parseString(result.body()).getAsJsonObject(), snapshot);
            snapshot.commit();
            return true;
        }
    }

    private boolean loadMessages(String conversationId) {
        try (MessageStore.Refresh refresh = messages.beginRefresh()) {
            return loadMessages(conversationId, refresh);
        } catch (RuntimeException malformed) {
            LOG.warn("Messenger history could not be parsed", malformed);
            return false;
        }
    }

    private boolean loadMessages(String conversationId, MessageStore.Refresh refresh) {
        String endpoint = messagesPath(conversationId);
        TreeMap<Long, Message> loaded = new TreeMap<>();
        long before = -1L;
        while (loaded.size() < HISTORY_LIMIT) {
            if (refresh.isRemoved(conversationId)) return true;
            String path = endpoint + "?limit=" + HISTORY_PAGE_SIZE;
            if (before > 0L) path += "&before=" + before;
            HttpResult result = session.request("GET", path, null);
            if (refresh.isRemoved(conversationId)) return true;
            if (!stateResponseOk(result, "history")) return false;
            JsonArray page = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("messages");
            List<Message> parsed = messageList(page);
            for (Message message : parsed) loaded.putIfAbsent(message.id(), message);
            if (parsed.size() < HISTORY_PAGE_SIZE || loaded.size() >= HISTORY_LIMIT) break;
            long nextBefore = loaded.firstKey();
            if (nextBefore <= 0L || (before > 0L && nextBefore >= before)) break;
            before = nextBefore;
        }
        refresh.install(conversationId, new ArrayList<>(loaded.values()));
        return true;
    }

    void handleEvent(String event, String data) {
        try {
            JsonObject root = JsonParser.parseString(data).getAsJsonObject();
            switch (event) {
                case "message" -> {
                    String conversationId = root.get("conversationId").getAsString();
                    if (GLOBAL_CONVERSATION_ID.equals(conversationId)) {
                        acceptGlobalMessage(root.getAsJsonObject("message"));
                    } else {
                        acceptMessage(conversationId, root.getAsJsonObject("message"));
                    }
                }
                case "message_update" -> replaceMessage(root.get("conversationId").getAsString(),
                        root.getAsJsonObject("message"));
                case "message_delete" -> removeMessage(root.get("conversationId").getAsString(),
                        root.get("messageId").getAsLong());
                case "presence" -> {
                    String userId = root.get("userId").getAsString();
                    boolean online = root.get("online").getAsBoolean();
                    boolean wasOnline = isUserOnline(userId);
                    roster.setPresence(userId, online, serverOf(root));
                    if (online && !wasOnline && isFriend(userId)) {
                        notice(NoticeKind.FRIEND_ONLINE, usernameFor(userId), null, null);
                    }
                }
                case "friend" -> {
                    JsonObject user = root.getAsJsonObject("user");
                    String userId = user.get("id").getAsString();
                    if ("added".equals(root.get("action").getAsString())) {
                        addFriendLocally(new Friend(userId, usernameOf(user), System.currentTimeMillis()),
                                root.has("online") && root.get("online").getAsBoolean());
                        SkinAvatarService.getInstance().preload(List.of(usernameOf(user)));
                    } else {
                        roster.removeFriend(userId);
                    }
                }
                case "friend_request" -> {
                    if (root.has("removedId")) {
                        removeRequestLocally(root.get("removedId").getAsLong());
                        return;
                    }
                    FriendRequest pushed = root.has("request") && root.get("request").isJsonObject()
                            ? requestOf(root.getAsJsonObject("request")) : null;
                    if (pushed == null) {
                        io.execute(this::refreshRequests);
                    } else {
                        roster.addRequest(pushed);
                        SkinAvatarService.getInstance().preload(List.of(pushed.requesterUsername()));
                        notice(NoticeKind.FRIEND_REQUEST, pushed.requesterUsername(), null, null);
                    }
                }
                case "block" -> {
                    String userId = root.get("userId").getAsString();
                    boolean nowBlocked = root.get("blocked").getAsBoolean();
                    roster.setBlockedBy(userId, nowBlocked);
                    if (nowBlocked) roster.removeFriend(userId);
                }
                case "read" -> roster.clearUnread(root.get("conversationId").getAsString());
                case "group" -> {
                    if ("removed".equals(root.get("action").getAsString())) {
                        removeGroupLocally(root.get("groupId").getAsString());
                        return;
                    }
                    Map<String, ChatRoster.MemberPresence> members = new HashMap<>();
                    Group parsed = groupOf(root.get("group"), false, members);
                    roster.upsertGroup(parsed, members);
                    List<String> names = new ArrayList<>();
                    parsed.members().forEach(member -> names.add(member.username()));
                    SkinAvatarService.getInstance().preload(names);
                }
                case "group_invite" -> {
                    if (root.has("removedId")) {
                        roster.removeInvite(root.get("removedId").getAsLong());
                    } else if (root.has("invite") && root.get("invite").isJsonObject()) {
                        GroupInvite invite = inviteOf(root.getAsJsonObject("invite"));
                        roster.addInvite(invite);
                        notice(NoticeKind.GROUP_INVITE, invite.inviterUsername(), invite.groupName(), invite.groupId());
                    } else {
                        io.execute(this::refreshGroups);
                    }
                }
                case "ping" -> {
                    String userId = root.get("userId").getAsString();
                    boolean admin = isAdmin(userId);
                    long lifetime = admin && root.has("durationSec")
                            ? Math.max(5, Math.min(600, root.get("durationSec").getAsInt())) * 1_000L : PING_LIFETIME_MS;
                    String label = admin && root.has("label") && !root.get("label").isJsonNull()
                            ? root.get("label").getAsString().replaceAll("[\\p{Cntrl}\u00A7]", "").strip() : null;
                    if (label != null && label.codePointCount(0, label.length()) > 48) {
                        label = label.substring(0, label.offsetByCodePoints(0, 48));
                    }
                    Ping ping = new Ping(userId, usernameOf(root), label,
                            root.get("serverKey").getAsString(), root.get("dimension").getAsString(),
                            root.get("x").getAsInt(), root.get("y").getAsInt(), root.get("z").getAsInt(),
                            System.currentTimeMillis() + lifetime);
                    pings.removeIf(existing -> existing.userId().equals(userId));
                    pings.add(ping);
                    while (pings.size() > 16) pings.remove(0);
                    if (admin) notice(NoticeKind.PING, ping.username(), label, null, ping);
                }
                default -> {
                }
            }
        } catch (RuntimeException malformed) {
            LOG.debug("Ignoring malformed messenger event {}", event, malformed);
        }
    }

    private String usernameFor(String userId) {
        for (Friend friend : roster.friends()) if (friend.id().equals(userId)) return friend.username();
        for (Group group : roster.groups()) {
            GroupMember member = group.member(userId);
            if (member != null) return member.username();
        }
        return "Unknown";
    }

    private void addFriendLocally(Friend friend, boolean online) {
        sentFriendRequests.remove(friend.id());
        roster.addFriend(friend, online);
    }

    private void removeRequestLocally(long requestId) {
        for (FriendRequest request : roster.outgoing()) {
            if (request.id() == requestId) sentFriendRequests.remove(request.targetId());
        }
        roster.removeRequest(requestId);
    }

    private void removeGroupLocally(String groupId) {
        messages.removeConversation(groupId);
        receipts.forget(groupId);
        roster.removeGroup(groupId);
    }

    private void acceptMessage(String conversationId, JsonObject message) {
        if (message == null || !message.has("id")) return;
        Message parsed = messageOf(message);
        if (!messages.append(conversationId, parsed)) return;

        boolean own = isSelf(parsed.senderId());
        boolean onScreen = conversationId.equals(selectedConversation);
        int bump = !own && !onScreen ? 1 : 0;
        if (!roster.message(conversationId, parsed, bump)) {
            io.execute(() -> {
                // A concurrent bootstrap may already have supplied the previously unknown chat.
                if (findConversation(conversationId) != null || getGroup(conversationId) != null) return;
                refreshConversations();
                refreshGroups();
            });
        }
        if (onScreen && !own) markRead(conversationId);
        if (!own && mentionsMe(parsed.text())) {
            notice(NoticeKind.MENTION, parsed.senderUsername(), parsed.text(), conversationId);
        } else if (!own && parsed.attachment() != null && parsed.attachment().isPoint()) {
            notice(NoticeKind.POINT, parsed.senderUsername(), parsed.text(), conversationId);
        } else if (!own && !onScreen) {
            notice(NoticeKind.MESSAGE, parsed.senderUsername(), parsed.text(), conversationId);
        }
    }

    private Conversation findConversation(String conversationId) {
        for (Conversation conversation : roster.conversations()) {
            if (conversation.id().equals(conversationId)) return conversation;
        }
        return null;
    }

    private void acceptGlobalMessage(JsonObject message) {
        if (message == null || !message.has("id")) return;
        Message parsed = messageOf(message);
        if (messages.append(GLOBAL_CONVERSATION_ID, parsed) && !isSelf(parsed.senderId()) && mentionsMe(parsed.text())) {
            notice(NoticeKind.MENTION, parsed.senderUsername(), parsed.text(), GLOBAL_CONVERSATION_ID);
        }
    }

    private static List<Message> messageList(JsonArray array) {
        List<Message> parsed = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonObject message = element.getAsJsonObject();
            if (message.has("id")) parsed.add(messageOf(message));
        }
        return parsed;
    }

    private static Message messageOf(JsonObject message) {
        return new Message(
                message.get("id").getAsLong(),
                message.has("sequence") ? message.get("sequence").getAsLong() : 0L,
                message.get("senderId").getAsString(),
                message.get("senderUsername").isJsonNull() ? "Unknown" : message.get("senderUsername").getAsString(),
                message.get("text").getAsString(),
                attachmentOf(message.get("attachment")),
                message.get("createdAt").getAsLong()
        );
    }

    private static Attachment attachmentOf(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        try {
            JsonObject object = element.getAsJsonObject();
            String type = object.has("type") ? object.get("type").getAsString() : "";
            return switch (type) {
                case "waypoint", "death" -> {
                    String serverKey = object.get("serverKey").getAsString();
                    String dimension = object.get("dimension").getAsString();
                    int x = object.get("x").getAsInt(), y = object.get("y").getAsInt(), z = object.get("z").getAsInt();
                    boolean valid = SERVER_KEY.matcher(serverKey).matches() && DIMENSION.matcher(dimension).matches()
                            && Math.abs(x) <= 30_000_000 && Math.abs(z) <= 30_000_000 && Math.abs(y) <= 4_096;
                    if (!valid) yield null;
                    String server = object.has("server") && object.get("server").isJsonPrimitive()
                            ? object.get("server").getAsString() : null;
                    if (server != null && (server.length() > 253 || !HOST.matcher(server).matches()
                            || !serverKey.equals(vorga.phazeclient.implement.messenger.ChatWorld.keyOf(server)))) {
                        server = null;
                    }
                    int color = object.has("color") ? object.get("color").getAsInt() : -1;
                    int display = object.has("display") ? object.get("display").getAsInt() : -1;
                    String realm = object.has("realm") && object.get("realm").isJsonPrimitive()
                            ? object.get("realm").getAsString() : null;
                    realm = vorga.phazeclient.implement.messenger.AnarchyDetector.isValidLabel(realm)
                            ? vorga.phazeclient.implement.messenger.AnarchyDetector.normalize(realm) : null;
                    yield new Attachment(type, serverKey, dimension, x, y, z, null, server,
                            color >= 0 && color <= 0xFFFFFF ? color : -1, display >= 0 && display <= 15 ? display : -1, realm);
                }
                case "config" -> {
                    String configId = object.get("configId").getAsString();
                    yield configId.length() <= 32 ? new Attachment(type, null, null, 0, 0, 0, configId, null, -1, -1, null) : null;
                }
                default -> null;
            };
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static final java.util.regex.Pattern SERVER_KEY = java.util.regex.Pattern.compile("[0-9a-f]{64}");
    public static final java.util.regex.Pattern HOST =
            java.util.regex.Pattern.compile("[a-z0-9][a-z0-9-]{0,62}(?:\\.[a-z0-9][a-z0-9-]{0,62})*");
    private static final java.util.regex.Pattern DIMENSION =
            java.util.regex.Pattern.compile("[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,48}");

    private static Friend friendOf(JsonObject row) {
        return new Friend(row.get("id").getAsString(), usernameOf(row),
                row.has("createdAt") ? row.get("createdAt").getAsLong() : 0L);
    }

    private static boolean onlineOf(JsonObject row) {
        return row.has("online") && !row.get("online").isJsonNull() && row.get("online").getAsBoolean();
    }

    private static ServerInfo serverOf(JsonObject row) {
        if (!row.has("server") || !row.get("server").isJsonObject()) return null;
        JsonObject server = row.getAsJsonObject("server");
        if (!server.has("name") || !server.has("address")) return null;
        return new ServerInfo(server.get("name").getAsString(), server.get("address").getAsString());
    }

    private static int intOf(JsonObject row, String field) {
        return row.has(field) && !row.get(field).isJsonNull() ? row.get(field).getAsInt() : 0;
    }

    private static FriendRequest requestOf(JsonObject row) {
        if (!"pending".equals(row.get("status").getAsString())) return null;
        JsonObject requester = row.getAsJsonObject("requester");
        JsonObject target = row.getAsJsonObject("target");
        return new FriendRequest(
                row.get("id").getAsLong(),
                requester.get("id").getAsString(), usernameOf(requester),
                target.get("id").getAsString(), usernameOf(target),
                row.get("status").getAsString(), row.get("createdAt").getAsLong()
        );
    }

    private static String requiredGroupText(JsonObject row, String field, String path) {
        JsonElement value = row.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().isBlank()) {
            throw new IllegalStateException("Missing or invalid " + path + "." + field);
        }
        return value.getAsString();
    }

    // Only the chat list owns previews and unread counts. Acknowledgements and live changes update membership.
    Group groupOf(JsonElement source, boolean withPreview, Map<String, ChatRoster.MemberPresence> players) {
        if (source == null || !source.isJsonObject()) throw new IllegalStateException("Missing or invalid group");
        JsonObject row = source.getAsJsonObject();
        String id = requiredGroupText(row, "id", "group");
        String name = requiredGroupText(row, "name", "group");
        String owner = requiredGroupText(row, "ownerId", "group");
        List<GroupMember> members = new ArrayList<>();
        if (row.has("members")) {
            if (!row.get("members").isJsonArray()) throw new IllegalStateException("Invalid group.members");
            for (JsonElement element : row.getAsJsonArray("members")) {
                if (!element.isJsonObject()) throw new IllegalStateException("Invalid group.members[]");
                JsonObject member = element.getAsJsonObject();
                String memberId = requiredGroupText(member, "id", "group.members[]");
                JsonElement role = member.get("role");
                members.add(new GroupMember(memberId, usernameOf(member),
                        role == null || role.isJsonNull() ? "member" : role.getAsString()));
                if (players != null && !isSelf(memberId) && (member.has("online") || member.has("server"))) {
                    players.put(memberId, new ChatRoster.MemberPresence(member.has("online") ? onlineOf(member) : null,
                            member.has("server"), serverOf(member)));
                }
            }
        }
        JsonElement lastMessage = withPreview ? row.get("lastMessage") : null;
        JsonObject last = lastMessage != null && lastMessage.isJsonObject() ? lastMessage.getAsJsonObject() : null;
        if (last != null && (!last.has("text") || !last.get("text").isJsonPrimitive()
                || !last.has("createdAt") || !last.get("createdAt").isJsonPrimitive())) {
            throw new IllegalStateException("Missing or invalid group.lastMessage.text or group.lastMessage.createdAt");
        }
        JsonElement sender = last == null ? null : last.get("senderUsername");
        return new Group(id, name, owner, List.copyOf(members),
                sender == null || sender.isJsonNull() ? null : sender.getAsString(),
                last == null ? "" : last.get("text").getAsString(),
                last == null ? 0L : last.get("createdAt").getAsLong(), withPreview ? intOf(row, "unreadCount") : 0);
    }

    private static GroupInvite inviteOf(JsonObject row) {
        JsonObject inviter = row.getAsJsonObject("inviter");
        return new GroupInvite(row.get("id").getAsLong(), row.get("groupId").getAsString(),
                row.get("groupName").getAsString(), inviter.get("id").getAsString(), usernameOf(inviter));
    }

    private static Conversation conversationOf(JsonObject conversation) {
        JsonObject participant = conversation.getAsJsonObject("participant");
        JsonObject last = conversation.get("lastMessage").isJsonNull()
                ? null : conversation.getAsJsonObject("lastMessage");
        return new Conversation(
                conversation.get("id").getAsString(),
                participant.get("id").getAsString(),
                usernameOf(participant),
                last == null ? "" : last.get("text").getAsString(),
                last == null ? 0L : last.get("createdAt").getAsLong(),
                intOf(conversation, "unreadCount")
        );
    }

    private static String usernameOf(JsonObject object) {
        return object != null && object.has("username") && !object.get("username").isJsonNull()
                ? object.get("username").getAsString() : "Unknown";
    }

    private static String stringField(String body, String field) {
        try {
            JsonObject object = JsonParser.parseString(body).getAsJsonObject();
            return object.has(field) && !object.get(field).isJsonNull() ? object.get(field).getAsString() : null;
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
