package vorga.phazeclient.base.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.function.UnaryOperator;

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
    private final Object listLock = new Object();
    private volatile List<Conversation> conversations = List.of();
    private volatile List<Friend> friends = List.of();
    private volatile List<FriendRequest> requests = List.of();
    private volatile List<FriendRequest> outgoing = List.of();
    private volatile List<Friend> blocked = List.of();
    private volatile Set<String> blockedBy = Set.of();
    private volatile List<Group> groups = List.of();
    private volatile List<GroupInvite> groupInvites = List.of();
    private volatile Set<String> teammates = Set.of();
    private final MessageStore messages = new MessageStore();
    private final MessengerSession session;
    private final MessengerStream stream;
    private final Map<String, Boolean> presence = new ConcurrentHashMap<>();
    private final Map<String, ServerInfo> servers = new ConcurrentHashMap<>();
    private final ReadReceipts receipts = new ReadReceipts(io, this::sendReadReceipt);
    private final Set<Runnable> queuedCompletions = ConcurrentHashMap.newKeySet();
    private final CopyOnWriteArrayList<Ping> pings = new CopyOnWriteArrayList<>();
    private final Set<String> sentFriendRequests = ConcurrentHashMap.newKeySet();
    private final Set<String> friendRequestsInFlight = ConcurrentHashMap.newKeySet();

    private volatile boolean stateLoaded;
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
            if (resync || !stateLoaded) io.execute(this::refreshState);
        }, this::handleEvent);
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        io.execute(this::ensureSessionAndRefresh);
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
        return stream.isConnected();
    }

    public void clearError() {
        if (session.active()) setStatus("Online");
    }

    public void reportBlocked(String code) {
        setStatus(code);
    }

    public List<Conversation> getConversations() {
        return conversations;
    }

    public List<Friend> getFriends() {
        List<Friend> sorted = new ArrayList<>(friends);
        sorted.sort(Comparator.comparing((Friend friend) -> !isUserOnline(friend.id())));
        return Collections.unmodifiableList(sorted);
    }

    public List<FriendRequest> getRequests() {
        return requests;
    }

    public List<FriendRequest> getOutgoingRequests() {
        return outgoing;
    }

    public List<Group> getGroups() {
        return groups;
    }

    public Group getGroup(String groupId) {
        if (groupId == null) return null;
        for (Group group : groups) if (group.id().equals(groupId)) return group;
        return null;
    }

    public List<GroupInvite> getGroupInvites() {
        return groupInvites;
    }

    public int getDirectUnread() {
        int total = 0;
        for (Conversation conversation : conversations) total += conversation.unreadCount();
        return total;
    }

    public int getGroupUnread() {
        int total = 0;
        for (Group group : groups) total += group.unreadCount();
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
        return blocked;
    }

    public boolean isBlockedBy(String userId) {
        return userId != null && blockedBy.contains(userId);
    }

    public boolean isBlocked(String userId) {
        if (userId == null) return false;
        for (Friend user : blocked) if (user.id().equals(userId)) return true;
        return false;
    }

    public boolean isFriend(String userId) {
        if (userId == null) return false;
        for (Friend friend : friends) if (friend.id().equals(userId)) return true;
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
        return presence.getOrDefault(userId, false);
    }

    public ServerInfo getServer(String userId) {
        if (userId == null || !isUserOnline(userId)) return null;
        return servers.get(userId);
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
        clearUnreadLocally(conversationId);
        receipts.mark(conversationId, last);
    }

    private boolean sendReadReceipt(String conversationId, long sequence) {
        if (!ensureSessionSync()) return false;
        JsonObject body = new JsonObject();
        body.addProperty("sequence", sequence);
        HttpResult result = session.request("POST", "/api/chat/conversations/" + conversationId + "/read", body.toString());
        return result.status() == 200 || result.status() == 204;
    }

    private void clearUnreadLocally(String conversationId) {
        synchronized (listLock) {
            replaceConversation(conversationId, conversation -> conversation.unreadCount() == 0 ? conversation
                    : new Conversation(conversation.id(), conversation.participantId(), conversation.username(),
                    conversation.lastText(), conversation.lastCreatedAt(), 0));
            replaceGroup(conversationId, group -> group.unreadCount() == 0 ? group
                    : withUnread(group, 0));
        }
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
        for (FriendRequest request : outgoing) if (request.targetId().equals(userId)) return true;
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
        for (FriendRequest incoming : requests) {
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

    public void openConversation(String participantId, Consumer<String> completion) {
        if (participantId == null || participantId.isBlank()) return;
        io.execute(() -> {
            if (!ensureSessionSync()) {
                if (completion != null) completion.accept(null);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("participantId", participantId);
            HttpResult result = session.request("POST", "/api/chat/conversations", body.toString());
            if (result.status() == 201 || result.status() == 200) {
                String conversationId = JsonParser.parseString(result.body()).getAsJsonObject()
                        .get("conversationId").getAsString();
                if (findConversation(conversationId) == null) refreshConversations();
                selectConversation(conversationId);
                if (completion != null) completion.accept(conversationId);
            } else {
                setStatus(parseError(result.body(), "Conversation unavailable"));
                if (completion != null) completion.accept(null);
            }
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
                removeFriendLocally(userId);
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
                synchronized (listLock) {
                    blocked = without(blocked, friend -> friend.id().equals(userId));
                }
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
        if (userId == null || userId.isBlank()) return;
        io.execute(() -> {
            if (!ensureSessionSync()) {
                if (completion != null) completion.accept(false);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            HttpResult result = session.request("POST", "/api/chat/friends/remove", body.toString());
            boolean success = result.status() == 200;
            setStatus(success ? "Friend removed" : parseError(result.body(), "Remove friend failed"));
            if (success) {
                removeFriendLocally(userId);
                refreshConversations();
            }
            if (completion != null) completion.accept(success);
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
            upsertGroup(group);
            return group.id();
        });
    }

    private Group acknowledgedGroup(HttpResult result, int expected) {
        if (result.status() != expected) {
            groupFailure(result);
            return null;
        }
        try {
            JsonObject row = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonObject("group");
            if (row == null) throw new IllegalStateException("Missing acknowledged group");
            Group parsed = groupOf(row, 0, null);
            if (parsed.id().isBlank()) throw new IllegalStateException("Empty acknowledged group ID");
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
            upsertGroup(group);
            removeInviteLocally(inviteId);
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
            removeInviteLocally(inviteId);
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
        if (groups.isEmpty()) {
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
        if (groups.isEmpty()) return;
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

    private void ensureSessionAndRefresh() {
        try {
            refreshState();
        } finally {
            stream.start();
        }
    }

    private void refreshState() {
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
        stateLoaded = loaded;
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

    private boolean bootstrap() {
        try (MessageStore.Refresh refresh = messages.beginRefresh()) {
            HttpResult result = session.request("GET", "/api/chat/bootstrap?history=none", null);
            if (result.status() == 404 || !stateResponseOk(result, "bootstrap")) return false;
            JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
            List<Friend> nextFriends = new ArrayList<>();
            Map<String, Boolean> nextPresence = new java.util.HashMap<>();
            Map<String, ServerInfo> nextServers = new java.util.HashMap<>();
            for (JsonElement element : root.getAsJsonArray("friends")) {
                JsonObject row = element.getAsJsonObject();
                Friend friend = friendOf(row);
                nextFriends.add(friend);
                nextPresence.put(friend.id(), onlineOf(row));
                ServerInfo server = serverOf(row);
                if (server != null) nextServers.put(friend.id(), server);
            }
            List<FriendRequest> nextRequests = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("requests")) {
                FriendRequest request = requestOf(element.getAsJsonObject());
                if (request != null) nextRequests.add(request);
            }
            List<FriendRequest> nextOutgoing = new ArrayList<>();
            if (root.has("outgoing")) {
                for (JsonElement element : root.getAsJsonArray("outgoing")) {
                    FriendRequest request = requestOf(element.getAsJsonObject());
                    if (request != null) nextOutgoing.add(request);
                }
            }
            List<Friend> nextBlocked = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("blocked")) nextBlocked.add(friendOf(element.getAsJsonObject()));
            Set<String> nextBlockedBy = new HashSet<>();
            for (JsonElement element : root.getAsJsonArray("blockedBy")) nextBlockedBy.add(element.getAsString());
            List<Conversation> nextConversations = new ArrayList<>();
            for (JsonElement element : root.getAsJsonArray("conversations")) {
                nextConversations.add(conversationOf(element.getAsJsonObject()));
            }
            List<Group> nextGroups = new ArrayList<>();
            if (root.has("groups")) {
                for (JsonElement element : root.getAsJsonArray("groups")) {
                    JsonObject row = element.getAsJsonObject();
                    nextGroups.add(groupOf(row, intOf(row, "unreadCount"), row.get("lastMessage")));
                    collectMemberPresence(row, nextPresence, nextServers);
                }
            }
            List<GroupInvite> nextInvites = new ArrayList<>();
            if (root.has("groupInvites")) {
                for (JsonElement element : root.getAsJsonArray("groupInvites")) nextInvites.add(inviteOf(element.getAsJsonObject()));
            }
            acceptPrivacySnapshot(privacyValue(root));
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

            presence.keySet().retainAll(nextPresence.keySet());
            presence.putAll(nextPresence);
            servers.clear();
            servers.putAll(nextServers);
            synchronized (listLock) {
                friends = List.copyOf(nextFriends);
                requests = List.copyOf(nextRequests);
                outgoing = List.copyOf(nextOutgoing);
                blocked = List.copyOf(nextBlocked);
                blockedBy = Set.copyOf(nextBlockedBy);
                conversations = List.copyOf(nextConversations);
                groups = List.copyOf(nextGroups);
                groupInvites = List.copyOf(nextInvites);
            }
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

    private void collectMemberPresence(JsonObject group, Map<String, Boolean> nextPresence, Map<String, ServerInfo> nextServers) {
        if (!group.has("members")) return;
        for (JsonElement element : group.getAsJsonArray("members")) {
            JsonObject member = element.getAsJsonObject();
            String id = member.get("id").getAsString();
            if (isSelf(id)) continue;
            if (member.has("online")) nextPresence.put(id, onlineOf(member));
            ServerInfo server = serverOf(member);
            if (server != null) nextServers.put(id, server);
        }
    }

    private void preloadAvatars() {
        Set<String> usernames = new HashSet<>();
        if (currentUser != null) usernames.add(currentUser.username());
        friends.forEach(friend -> usernames.add(friend.username()));
        blocked.forEach(friend -> usernames.add(friend.username()));
        conversations.forEach(conversation -> usernames.add(conversation.username()));
        groups.forEach(group -> group.members().forEach(member -> usernames.add(member.username())));
        requests.forEach(request -> usernames.add(request.requesterUsername()));
        outgoing.forEach(request -> usernames.add(request.targetUsername()));
        getGlobalMessages().forEach(message -> usernames.add(message.senderUsername()));
        SkinAvatarService.getInstance().preload(usernames);
    }

    private boolean refreshFriends() {
        HttpResult result = session.request("GET", "/api/chat/friends", null);
        if (!stateResponseOk(result, "friends")) return false;
        JsonArray array = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("friends");
        List<Friend> next = new ArrayList<>();
        for (JsonElement element : array) {
            JsonObject row = element.getAsJsonObject();
            Friend friend = friendOf(row);
            next.add(friend);
            presence.put(friend.id(), onlineOf(row));
            ServerInfo server = serverOf(row);
            if (server != null) servers.put(friend.id(), server);
            else servers.remove(friend.id());
        }
        synchronized (listLock) {
            friends = List.copyOf(next);
        }
        return true;
    }

    private boolean refreshRequests() {
        HttpResult result = session.request("GET", "/api/chat/friends/requests", null);
        if (!stateResponseOk(result, "requests")) return false;
        JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
        List<FriendRequest> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("requests")) {
            FriendRequest request = requestOf(element.getAsJsonObject());
            if (request != null) next.add(request);
        }
        List<FriendRequest> nextOutgoing = new ArrayList<>();
        if (root.has("outgoing")) {
            for (JsonElement element : root.getAsJsonArray("outgoing")) {
                FriendRequest request = requestOf(element.getAsJsonObject());
                if (request != null) nextOutgoing.add(request);
            }
        }
        synchronized (listLock) {
            requests = List.copyOf(next);
            if (root.has("outgoing")) outgoing = List.copyOf(nextOutgoing);
        }
        List<String> names = new ArrayList<>();
        next.forEach(request -> names.add(request.requesterUsername()));
        nextOutgoing.forEach(request -> names.add(request.targetUsername()));
        SkinAvatarService.getInstance().preload(names);
        return true;
    }

    private boolean refreshBlocked() {
        HttpResult result = session.request("GET", "/api/chat/friends/blocked", null);
        if (!stateResponseOk(result, "blocked users")) return false;
        JsonArray array = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("blocked");
        List<Friend> next = new ArrayList<>();
        for (JsonElement element : array) next.add(friendOf(element.getAsJsonObject()));
        synchronized (listLock) {
            blocked = List.copyOf(next);
        }
        return true;
    }

    private boolean refreshGroups() {
        HttpResult result = session.request("GET", "/api/chat/groups", null);
        if (result.status() == 404) return true;
        if (!stateResponseOk(result, "groups")) return false;
        JsonObject root = JsonParser.parseString(result.body()).getAsJsonObject();
        List<Group> next = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("groups")) {
            JsonObject row = element.getAsJsonObject();
            next.add(groupOf(row, intOf(row, "unreadCount"), row.get("lastMessage")));
            Map<String, Boolean> memberPresence = new java.util.HashMap<>();
            Map<String, ServerInfo> memberServers = new java.util.HashMap<>();
            collectMemberPresence(row, memberPresence, memberServers);
            presence.putAll(memberPresence);
            servers.putAll(memberServers);
        }
        List<GroupInvite> nextInvites = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("invites")) nextInvites.add(inviteOf(element.getAsJsonObject()));
        synchronized (listLock) {
            groups = List.copyOf(next);
            groupInvites = List.copyOf(nextInvites);
        }
        return true;
    }

    private boolean loadGlobalMessages() {
        return loadMessages(GLOBAL_CONVERSATION_ID);
    }

    private boolean ensureSessionSync() {
        return session.ensure();
    }

    private boolean refreshConversations() {
        HttpResult result = session.request("GET", "/api/chat/conversations", null);
        if (!stateResponseOk(result, "conversations")) {
            setStatus(parseError(result.body(), "Conversations unavailable"));
            return false;
        }
        JsonArray array = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonArray("conversations");
        List<Conversation> next = new ArrayList<>();
        for (JsonElement element : array) next.add(conversationOf(element.getAsJsonObject()));
        synchronized (listLock) {
            conversations = List.copyOf(next);
        }
        return true;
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
            String path = endpoint + "?limit=" + HISTORY_PAGE_SIZE;
            if (before > 0L) path += "&before=" + before;
            HttpResult result = session.request("GET", path, null);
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
                    boolean wasOnline = presence.getOrDefault(userId, false);
                    presence.put(userId, online);
                    ServerInfo server = serverOf(root);
                    if (server != null) servers.put(userId, server);
                    else servers.remove(userId);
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
                        removeFriendLocally(userId);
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
                        synchronized (listLock) {
                            List<FriendRequest> next = new ArrayList<>(without(requests, request -> request.id() == pushed.id()));
                            next.add(0, pushed);
                            requests = List.copyOf(next);
                        }
                        SkinAvatarService.getInstance().preload(List.of(pushed.requesterUsername()));
                        notice(NoticeKind.FRIEND_REQUEST, pushed.requesterUsername(), null, null);
                    }
                }
                case "block" -> {
                    String userId = root.get("userId").getAsString();
                    boolean nowBlocked = root.get("blocked").getAsBoolean();
                    synchronized (listLock) {
                        Set<String> next = new HashSet<>(blockedBy);
                        if (nowBlocked) next.add(userId);
                        else next.remove(userId);
                        blockedBy = Set.copyOf(next);
                    }
                    if (nowBlocked) removeFriendLocally(userId);
                }
                case "read" -> clearUnreadLocally(root.get("conversationId").getAsString());
                case "group" -> {
                    if ("removed".equals(root.get("action").getAsString())) {
                        removeGroupLocally(root.get("groupId").getAsString());
                        return;
                    }
                    JsonObject group = root.getAsJsonObject("group");
                    Group existing = getGroup(group.get("id").getAsString());
                    Group parsed = groupOf(group, existing == null ? 0 : existing.unreadCount(), null);
                    if (existing != null) {
                        parsed = new Group(parsed.id(), parsed.name(), parsed.ownerId(), parsed.members(),
                                existing.lastSender(), existing.lastText(), existing.lastCreatedAt(), existing.unreadCount());
                    }
                    Map<String, Boolean> memberPresence = new java.util.HashMap<>();
                    Map<String, ServerInfo> memberServers = new java.util.HashMap<>();
                    collectMemberPresence(group, memberPresence, memberServers);
                    presence.putAll(memberPresence);
                    servers.putAll(memberServers);
                    upsertGroup(parsed);
                    List<String> names = new ArrayList<>();
                    parsed.members().forEach(member -> names.add(member.username()));
                    SkinAvatarService.getInstance().preload(names);
                }
                case "group_invite" -> {
                    if (root.has("removedId")) {
                        removeInviteLocally(root.get("removedId").getAsLong());
                    } else if (root.has("invite") && root.get("invite").isJsonObject()) {
                        GroupInvite invite = inviteOf(root.getAsJsonObject("invite"));
                        synchronized (listLock) {
                            List<GroupInvite> next = new ArrayList<>(without(groupInvites, existing -> existing.id() == invite.id()));
                            next.add(0, invite);
                            groupInvites = List.copyOf(next);
                        }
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
        for (Friend friend : friends) if (friend.id().equals(userId)) return friend.username();
        for (Group group : groups) {
            GroupMember member = group.member(userId);
            if (member != null) return member.username();
        }
        return "Unknown";
    }

    private void addFriendLocally(Friend friend, boolean online) {
        sentFriendRequests.remove(friend.id());
        presence.put(friend.id(), online);
        synchronized (listLock) {
            List<Friend> next = new ArrayList<>(without(friends, existing -> existing.id().equals(friend.id())));
            next.add(friend);
            next.sort(Comparator.comparing((Friend item) -> item.username().toLowerCase()));
            friends = List.copyOf(next);
            outgoing = without(outgoing, request -> request.targetId().equals(friend.id()));
            requests = without(requests, request -> request.requesterId().equals(friend.id()));
        }
    }

    private void removeFriendLocally(String userId) {
        if (!isInAnyGroup(userId)) {
            presence.remove(userId);
            servers.remove(userId);
        }
        synchronized (listLock) {
            friends = without(friends, friend -> friend.id().equals(userId));
        }
    }

    private boolean isInAnyGroup(String userId) {
        for (Group group : groups) if (group.member(userId) != null) return true;
        return false;
    }

    private void removeRequestLocally(long requestId) {
        synchronized (listLock) {
            for (FriendRequest request : outgoing) {
                if (request.id() == requestId) sentFriendRequests.remove(request.targetId());
            }
            requests = without(requests, request -> request.id() == requestId);
            outgoing = without(outgoing, request -> request.id() == requestId);
        }
    }

    private void removeInviteLocally(long inviteId) {
        synchronized (listLock) {
            groupInvites = without(groupInvites, invite -> invite.id() == inviteId);
        }
    }

    private void upsertGroup(Group group) {
        synchronized (listLock) {
            if (!replaceGroup(group.id(), ignored -> group)) {
                List<Group> next = new ArrayList<>(groups);
                next.add(0, group);
                groups = List.copyOf(next);
            }
        }
    }

    private void removeGroupLocally(String groupId) {
        messages.removeConversation(groupId);
        receipts.forget(groupId);
        synchronized (listLock) {
            groups = without(groups, group -> group.id().equals(groupId));
        }
    }

    private void acceptMessage(String conversationId, JsonObject message) {
        if (message == null || !message.has("id")) return;
        Message parsed = messageOf(message);
        if (!messages.append(conversationId, parsed)) return;

        boolean own = isSelf(parsed.senderId());
        boolean onScreen = conversationId.equals(selectedConversation);
        int bump = !own && !onScreen ? 1 : 0;
        boolean known;
        synchronized (listLock) {
            known = updateConversation(conversationId, conversation -> new Conversation(
                    conversation.id(), conversation.participantId(), conversation.username(),
                    parsed.text(), parsed.createdAt(), conversation.unreadCount() + bump));
            if (!known) {
                known = updateGroup(conversationId, group -> new Group(group.id(), group.name(), group.ownerId(),
                        group.members(), parsed.senderUsername(), parsed.text(), parsed.createdAt(),
                        group.unreadCount() + bump));
            }
        }
        if (!known) {
            io.execute(() -> {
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

    private boolean updateConversation(String conversationId, UnaryOperator<Conversation> update) {
        List<Conversation> next = new ArrayList<>(conversations.size());
        Conversation updated = null;
        for (Conversation conversation : conversations) {
            if (conversation.id().equals(conversationId)) updated = update.apply(conversation);
            else next.add(conversation);
        }
        if (updated == null) return false;
        next.add(0, updated);
        conversations = List.copyOf(next);
        return true;
    }

    private boolean replaceConversation(String conversationId, UnaryOperator<Conversation> update) {
        List<Conversation> next = new ArrayList<>(conversations.size());
        boolean found = false;
        for (Conversation conversation : conversations) {
            if (conversation.id().equals(conversationId)) {
                next.add(update.apply(conversation));
                found = true;
            } else {
                next.add(conversation);
            }
        }
        if (found) conversations = List.copyOf(next);
        return found;
    }

    private boolean updateGroup(String groupId, UnaryOperator<Group> update) {
        List<Group> next = new ArrayList<>(groups.size());
        Group updated = null;
        for (Group group : groups) {
            if (group.id().equals(groupId)) updated = update.apply(group);
            else next.add(group);
        }
        if (updated == null) return false;
        next.add(0, updated);
        groups = List.copyOf(next);
        return true;
    }

    private boolean replaceGroup(String groupId, UnaryOperator<Group> update) {
        List<Group> next = new ArrayList<>(groups.size());
        boolean found = false;
        for (Group group : groups) {
            if (group.id().equals(groupId)) {
                next.add(update.apply(group));
                found = true;
            } else {
                next.add(group);
            }
        }
        if (found) groups = List.copyOf(next);
        return found;
    }

    private static Group withUnread(Group group, int unread) {
        return new Group(group.id(), group.name(), group.ownerId(), group.members(),
                group.lastSender(), group.lastText(), group.lastCreatedAt(), unread);
    }

    private Conversation findConversation(String conversationId) {
        for (Conversation conversation : conversations) {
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

    private static <T> List<T> without(List<T> source, java.util.function.Predicate<T> remove) {
        List<T> next = new ArrayList<>(source.size());
        for (T item : source) if (!remove.test(item)) next.add(item);
        return List.copyOf(next);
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

    private static Group groupOf(JsonObject row, int unread, JsonElement lastMessage) {
        List<GroupMember> members = new ArrayList<>();
        if (row.has("members")) {
            for (JsonElement element : row.getAsJsonArray("members")) {
                JsonObject member = element.getAsJsonObject();
                members.add(new GroupMember(member.get("id").getAsString(), usernameOf(member),
                        member.has("role") ? member.get("role").getAsString() : "member"));
            }
        }
        JsonObject last = lastMessage != null && lastMessage.isJsonObject() ? lastMessage.getAsJsonObject() : null;
        return new Group(
                row.get("id").getAsString(),
                row.get("name").getAsString(),
                row.get("ownerId").getAsString(),
                List.copyOf(members),
                last == null || last.get("senderUsername").isJsonNull() ? null : last.get("senderUsername").getAsString(),
                last == null ? "" : last.get("text").getAsString(),
                last == null ? 0L : last.get("createdAt").getAsLong(),
                unread
        );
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
