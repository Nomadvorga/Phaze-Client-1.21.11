package vorga.phazeclient.base.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.ChatRoster;
import vorga.phazeclient.implement.messenger.MessageStore;
import vorga.phazeclient.implement.messenger.MessengerFriendRequests;
import vorga.phazeclient.implement.messenger.MessengerGroups;
import vorga.phazeclient.implement.messenger.MessengerPayloads;
import vorga.phazeclient.implement.messenger.MessengerPrivacy;
import vorga.phazeclient.implement.messenger.MessengerRequests;
import vorga.phazeclient.implement.messenger.MessengerTeammates;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerSession.Post;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.MessengerSync;
import vorga.phazeclient.implement.messenger.ReadReceipts;
import vorga.phazeclient.implement.messenger.model.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.MessengerPayloads.*;
import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;

public final class MessengerService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");

    public static final String BLOCKED_BY_RECIPIENT = "blocked_by_recipient";
    public static final String RECIPIENT_BLOCKED = "recipient_blocked";
    public static final String MESSAGE_BLOCKED = MessengerSession.MESSAGE_BLOCKED;
    public static final String FRIEND_REQUEST_SELF = MessengerFriendRequests.FRIEND_REQUEST_SELF;

    private static final class Holder {
        private static final MessengerService INSTANCE = new MessengerService();
    }

    public static MessengerService getInstance() {
        return Holder.INSTANCE;
    }

    public static final java.util.regex.Pattern HOST = MessengerPayloads.HOST;
    public static final String ADMIN_USER_ID = "000000000000000000000000000000ad";

    public static boolean isAdmin(String userId) {
        return ADMIN_USER_ID.equals(userId);
    }

    private final AtomicBoolean started = new AtomicBoolean(false);
    private volatile boolean stopped;
    private final ChatRoster roster = new ChatRoster();
    private final MessageStore messages = new MessageStore();
    // Guarded by messages. Leaving invalidates queued and in-flight sends even if the same group is rejoined.
    private final Map<String, String> pendingGroupSends = new HashMap<>();
    private final Consumer<Iterable<String>> preload;
    private final MessengerSession session;
    private final MessengerStream stream;
    private final MessengerRequests requests;
    private final MessengerPrivacy privacy;
    private final MessengerTeammates teammates;
    private final ReadReceipts receipts;
    private final MessengerSync sync;
    private final MessengerFriendRequests friendRequests;
    private final MessengerGroups groups;
    private final CopyOnWriteArrayList<Ping> pings = new CopyOnWriteArrayList<>();

    private volatile boolean firstRefreshComplete;
    private ScheduledFuture<?> stateRetry;
    private long stateRetryDelayMs = 5_000L;
    private volatile String status = "Offline";
    private volatile long statusChangedAt;
    private volatile String selectedConversation;
    private volatile ChatUser currentUser;
    private volatile Consumer<Notice> noticeListener;

    public static final String GLOBAL_CONVERSATION_ID = Conversation.GLOBAL_CONVERSATION_ID;
    private static final long PING_LIFETIME_MS = 10_000L;

    private MessengerService() {
        this(new MessengerHttp(() -> RemoteRulesService.getInstance().getApiBase(), 40_000),
                MessengerAccount::current, names -> SkinAvatarService.getInstance().preload(names),
                MessengerStream.Timing.DEFAULT);
    }

    MessengerService(MessengerSession.Transport transport, Supplier<MessengerSession.Account> account,
                     Consumer<Iterable<String>> preload, MessengerStream.Timing timing) {
        this.preload = preload;
        session = new MessengerSession(transport, account, this::setStatus, this::loggedIn);
        requests = new MessengerRequests(session, this::setStatus);
        receipts = requests.readReceipts(this::sendReadReceipt);
        privacy = new MessengerPrivacy(session, requests);
        sync = new MessengerSync(session, roster, messages, privacy, () -> currentUser, this::setStatus,
                requests, () -> selectedConversation);
        friendRequests = new MessengerFriendRequests(session, requests, sync, roster, this::isSelf, this::setStatus,
                preload::accept);
        groups = new MessengerGroups(session, requests, sync, roster, this::setStatus, this::removeGroupLocally);
        teammates = new MessengerTeammates(session, requests);
        stream = new MessengerStream(session, this::setStatus, resync -> {
            if (stopped) return;
            receipts.retryPending();
            requests.post(() -> {
                boolean loaded = refreshState();
                if (!loaded && !resync && !Thread.currentThread().isInterrupted()) refreshState();
            });
        }, this::handleEvent, timing);
    }

    public void start() {
        if (stopped || !started.compareAndSet(false, true)) return;
        // Subscribe first. A healthy launch needs one snapshot and has no gap before the event stream.
        stream.start();
        // A blocked or unsupported SSE endpoint must not prevent loading the HTTP state.
        requests.schedule(() -> {
            if (!stream.isConnected() && !firstRefreshComplete) refreshState();
        }, 2L, TimeUnit.SECONDS);
    }

    public synchronized void setNoticeListener(Consumer<Notice> listener) {
        if (!stopped) noticeListener = listener;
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

    private synchronized void loggedIn(ChatUser user) {
        if (!stopped) currentUser = user;
    }

    private synchronized void setStatus(String next) {
        if (stopped) return;
        status = next;
        statusChangedAt = System.currentTimeMillis();
    }

    public boolean isConnected() {
        return !stopped && firstRefreshComplete && stream.isConnected();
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
        ChatUser self = currentUser;
        return roster.friendsOnlineFirst(self == null ? null : self.id(), stream.isConnected());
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
        friendRequests.refreshAsync();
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
        return friendRequests.isFriend(userId);
    }

    public ChatUser getCurrentUser() {
        return currentUser;
    }

    public int getOnlineCount() {
        return RemoteRulesService.getInstance().getOnlineCount();
    }

    public boolean isUserOnline(String userId) {
        if (userId == null || userId.isBlank()) return false;
        if (isSelf(userId)) return stream.isConnected();
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && info.online();
    }

    public ServerInfo getServer(String userId) {
        if (userId == null || userId.isBlank()) return null;
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && (isSelf(userId) ? stream.isConnected() : info.online()) ? info.server() : null;
    }

    public boolean isSharingServer() {
        return privacy.sharing();
    }

    public List<Message> getMessages(String conversationId) {
        return messages.get(conversationId);
    }

    public List<Message> getGlobalMessages() {
        return messages.get(GLOBAL_CONVERSATION_ID);
    }

    public Set<String> getTeammates() {
        return teammates.names();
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
        synchronized (this) {
            if (stopped) return;
            selectedConversation = conversationId;
        }
        if (conversationId == null) return;
        if (!messages.hasHistory(conversationId)) {
            requests.post(() -> {
                if (!conversationId.equals(selectedConversation)) return;
                if (!messages.hasHistory(conversationId) && (!ensureSessionSync() || !sync.loadMessages(conversationId))) return;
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
        String clientMessageId = UUID.randomUUID().toString();
        String groupSendId;
        synchronized (messages) {
            groupSendId = !global && getGroup(conversationId) != null ? clientMessageId : null;
            if (groupSendId != null) pendingGroupSends.put(groupSendId, conversationId);
        }
        Consumer<Boolean> finished = groupSendId == null ? completion : success -> {
            synchronized (messages) {
                pendingGroupSends.remove(groupSendId);
            }
            complete(completion, success);
        };
        requests.submitSend(finished, () -> {
            if (groupSendId != null && !currentGroupSend(conversationId, groupSendId)) return false;
            JsonObject body = new JsonObject();
            body.addProperty("clientMessageId", clientMessageId);
            body.addProperty("text", text.strip());
            if (attachment != null) body.add("attachment", attachment);
            Post post = session.post(MessengerSync.messagesPath(conversationId), body.toString());
            if (post.result().status() != 201 && post.result().status() != 200) {
                post.reportFailure("Send failed");
                return false;
            }
            Message message = post.decode("Send failed", root -> messageOf(root.getAsJsonObject("message")));
            if (message == null) return false;
            // Keep a valid ACK even if the session or group was replaced while the POST was in flight.
            post.apply(() -> {
                synchronized (messages) {
                    if (groupSendId != null && !currentGroupSend(conversationId, groupSendId)) return;
                    if (messages.append(conversationId, message) && !global && !roster.message(conversationId, message, 0)) {
                        refreshUnknownConversation(conversationId, post);
                    }
                }
                setStatus("Online");
            });
            return true;
        });
    }

    public void editPoint(String conversationId, long messageId, String text, JsonObject attachment, Consumer<Boolean> completion) {
        if (conversationId == null || conversationId.isBlank() || messageId <= 0L || attachment == null
                || text == null || text.isBlank()) {
            complete(completion, false);
            return;
        }
        requests.submit("Edit failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("text", text.strip());
            body.add("attachment", attachment);
            Post post = session.post(MessengerSync.messagesPath(conversationId) + "/" + messageId + "/point", body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Edit failed");
                return false;
            }
            Message edited = post.decode("Edit failed", root -> messageOf(root.getAsJsonObject("message")));
            if (edited == null) return false;
            post.apply(() -> changeMessage(conversationId, edited.id(), edited));
            return true;
        });
    }

    public void deletePoint(String conversationId, long messageId, Consumer<Boolean> completion) {
        if (conversationId == null || conversationId.isBlank() || messageId <= 0L) {
            complete(completion, false);
            return;
        }
        requests.submit("Delete failed", completion, () -> {
            Post post = session.post(MessengerSync.messagesPath(conversationId) + "/" + messageId + "/delete", "{}");
            if (post.result().status() != 200) {
                post.reportFailure("Delete failed");
                return false;
            }
            post.apply(() -> removeMessage(conversationId, messageId));
            return true;
        });
    }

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
        Message edited = messageOf(message);
        changeMessage(conversationId, edited.id(), edited);
    }

    private void removeMessage(String conversationId, long messageId) {
        changeMessage(conversationId, messageId, null);
    }

    private void changeMessage(String conversationId, long messageId, Message edited) {
        synchronized (messages) {
            List<Message> before = messages.get(conversationId);
            if (edited == null) messages.delete(conversationId, messageId);
            else messages.edit(conversationId, edited);
            if (GLOBAL_CONVERSATION_ID.equals(conversationId)) return;
            Message previous = before.isEmpty() ? null : before.getLast();
            List<Message> after = messages.get(conversationId);
            Message preview = edited != null || after.isEmpty() ? edited : after.getLast();
            roster.revisePreview(conversationId, messageId, previous, preview);
        }
    }

    public void addFriendByUsername(String username) {
        addFriendByUsername(username, null);
    }

    public void addFriendByUsername(String username, Consumer<Boolean> completion) {
        friendRequests.addByUsername(username, completion);
    }

    public void sendFriendRequest(String userId, Consumer<Boolean> completion) {
        friendRequests.send(userId, completion);
    }

    public boolean hasSentFriendRequest(String userId) {
        return friendRequests.hasSent(userId);
    }

    public boolean isSelf(String userId) {
        ChatUser me = currentUser;
        return userId != null && me != null && userId.equals(me.id());
    }

    public void cancelFriendRequest(long requestId, Consumer<Boolean> completion) {
        friendRequests.cancel(requestId, completion);
    }

    /** Resolve the direct conversation. Only its still-visible UI may select it and mark it read. */
    public void openConversation(String participantId, Consumer<String> completion) {
        if (participantId == null || participantId.isBlank()) {
            complete(completion, null);
            return;
        }
        requests.submit("Conversation unavailable", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("participantId", participantId);
            Post post = session.post("/api/chat/conversations", body.toString());
            if (post.result().status() != 201 && post.result().status() != 200) {
                post.reportFailure("Conversation unavailable");
                return null;
            }
            String id = post.decode("Conversation unavailable", root -> root.get("conversationId").getAsString());
            if (id == null || !post.isCurrent()) return null;
            Conversation chat = findConversation(id);
            if (chat == null && sync.refreshConversations()) chat = findConversation(id);
            if (chat == null || !participantId.equals(chat.participantId())) {
                post.apply(() -> setStatus("Conversation unavailable"));
                return null;
            }
            return post.isCurrent() ? id : null;
        });
    }

    public void blockUser(String userId) {
        if (userId == null || userId.isBlank()) return;
        requests.post(() -> {
            if (!ensureSessionSync()) return;
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            Post post = session.post("/api/chat/friends/block", body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Block failed");
                return;
            }
            if (post.apply(() -> {
                setStatus("User blocked");
                roster.removeFriend(userId);
            })) sync.refreshBlocked();
        });
    }

    public void unblockUser(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank()) {
            complete(completion, false);
            return;
        }
        requests.submit("Unblock failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            Post post = session.post("/api/chat/friends/unblock", body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Unblock failed");
                return false;
            }
            post.apply(() -> {
                setStatus("User unblocked");
                roster.unblock(userId);
            });
            return true;
        });
    }

    public void acceptFriendRequest(long requestId) {
        friendRequests.accept(requestId);
    }

    public void declineFriendRequest(long requestId, Consumer<Boolean> completion) {
        friendRequests.decline(requestId, completion);
    }

    public void removeFriend(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank()) {
            complete(completion, false);
            return;
        }
        requests.submit("Remove friend failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            Post post = session.post("/api/chat/friends/remove", body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Remove friend failed");
                return false;
            }
            if (post.apply(() -> {
                setStatus("Friend removed");
                roster.removeFriend(userId);
            })) refreshStatePart("conversations", sync::refreshConversations);
            return true;
        });
    }

    public void createGroup(String name, Collection<String> inviteIds, Consumer<String> completion) {
        groups.createGroup(name, inviteIds, completion);
    }

    public void renameGroup(String groupId, String name, Consumer<Boolean> completion) {
        groups.renameGroup(groupId, name, completion);
    }

    public void inviteToGroup(String groupId, String userId, Consumer<Boolean> completion) {
        groups.inviteToGroup(groupId, userId, completion);
    }

    public void kickFromGroup(String groupId, String userId, Consumer<Boolean> completion) {
        groups.kickFromGroup(groupId, userId, completion);
    }

    public void setGroupRole(String groupId, String userId, String role, Consumer<Boolean> completion) {
        groups.setGroupRole(groupId, userId, role, completion);
    }

    public void leaveGroup(String groupId, Consumer<Boolean> completion) {
        groups.leaveGroup(groupId, completion);
    }

    public void deleteGroup(String groupId, Consumer<Boolean> completion) {
        groups.deleteGroup(groupId, completion);
    }

    public void acceptGroupInvite(long inviteId, Consumer<String> completion) {
        groups.acceptGroupInvite(inviteId, completion);
    }

    public void declineGroupInvite(long inviteId, Consumer<Boolean> completion) {
        groups.declineGroupInvite(inviteId, completion);
    }

    public void setShareServer(boolean share, Consumer<Boolean> completion) {
        privacy.setShareServer(share, completion);
    }

    public void refreshTeammatesAsync() {
        if (roster.groups().isEmpty()) teammates.clear();
        else teammates.refresh();
    }

    public void clearTeammates() {
        teammates.clear();
    }

    public void sendPing(String serverKey, String dimension, int x, int y, int z) {
        if (roster.groups().isEmpty()) return;
        requests.post(() -> {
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
        synchronized (this) {
            if (stopped) return;
            setStatus("Offline");
            stopped = true;
            noticeListener = null;
            currentUser = null;
            selectedConversation = null;
            pings.clear();
        }
        session.close();
        stream.close();
        receipts.close();
        teammates.clear();
        privacy.close();
        synchronized (messages) {
            pendingGroupSends.clear();
            messages.close();
            roster.close();
        }
        requests.close();
    }

    private boolean refreshState() {
        if (stopped) return false;
        if (stateRetry != null) {
            stateRetry.cancel(false);
            stateRetry = null;
        }
        boolean loaded = false;
        try {
            if (ensureSessionSync()) {
                MessengerSync.Bootstrap result = refreshSnapshot();
                loaded = result == MessengerSync.Bootstrap.COMPLETE;
                if (result == MessengerSync.Bootstrap.FALLBACK) {
                    loaded = refreshStatePart("friends", sync::refreshFriends);
                    loaded &= refreshStatePart("requests", friendRequests::refresh);
                    loaded &= refreshStatePart("blocked users", sync::refreshBlocked);
                    loaded &= refreshStatePart("conversations", sync::refreshConversations);
                    loaded &= refreshStatePart("groups", sync::refreshGroups);
                    loaded &= refreshStatePart("global history", this::loadGlobalMessages);
                }
            }
        } catch (RuntimeException failure) {
            LOG.warn("Messenger state could not be loaded", failure);
        }
        if (stopped) return false;
        firstRefreshComplete = true;
        if (loaded) {
            stateRetryDelayMs = 5_000L;
        } else {
            long delay = stateRetryDelayMs;
            stateRetryDelayMs = Math.min(300_000L, delay * 2L);
            stateRetry = requests.schedule(this::refreshState, delay, TimeUnit.MILLISECONDS);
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

    boolean bootstrap() {
        return refreshSnapshot() == MessengerSync.Bootstrap.COMPLETE;
    }

    private MessengerSync.Bootstrap refreshSnapshot() {
        MessengerSync.Bootstrap result = sync.bootstrap();
        if (result != MessengerSync.Bootstrap.COMPLETE) return result;
        setStatus("Online");
        String selected = selectedConversation;
        if (selected != null) markRead(selected);
        return result;
    }

    private void preloadAvatars() {
        Set<String> usernames = new HashSet<>();
        ChatUser self = currentUser;
        if (self != null) usernames.add(self.username());
        roster.friends().forEach(friend -> usernames.add(friend.username()));
        roster.blocked().forEach(friend -> usernames.add(friend.username()));
        roster.conversations().forEach(conversation -> usernames.add(conversation.username()));
        roster.groups().forEach(group -> group.members().forEach(member -> usernames.add(member.username())));
        roster.incoming().forEach(request -> usernames.add(request.requesterUsername()));
        roster.outgoing().forEach(request -> usernames.add(request.targetUsername()));
        getGlobalMessages().forEach(message -> usernames.add(message.senderUsername()));
        preload.accept(usernames);
    }

    private boolean loadGlobalMessages() {
        return sync.loadMessages(GLOBAL_CONVERSATION_ID);
    }

    private boolean ensureSessionSync() {
        return session.ensure();
    }

    void handleEvent(String event, String data) {
        if (stopped) return;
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
                        friendRequests.friendAdded(new Friend(userId, usernameOf(user), System.currentTimeMillis()),
                                root.has("online") && root.get("online").getAsBoolean());
                        preload.accept(List.of(usernameOf(user)));
                    } else {
                        roster.removeFriend(userId);
                    }
                }
                case "friend_request" -> {
                    FriendRequest pushed = friendRequests.onRequestEvent(root);
                    if (pushed != null) notice(NoticeKind.FRIEND_REQUEST, pushed.requesterUsername(), null, null);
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
                    preload.accept(names);
                }
                case "group_invite" -> {
                    if (root.has("removedId")) {
                        roster.removeInvite(root.get("removedId").getAsLong());
                    } else if (root.has("invite") && root.get("invite").isJsonObject()) {
                        GroupInvite invite = inviteOf(root.getAsJsonObject("invite"));
                        roster.addInvite(invite);
                        notice(NoticeKind.GROUP_INVITE, invite.inviterUsername(), invite.groupName(), invite.groupId());
                    } else {
                        requests.post(sync::refreshGroups);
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
                    synchronized (this) {
                        if (stopped) return;
                        pings.removeIf(existing -> existing.userId().equals(userId));
                        pings.add(ping);
                        while (pings.size() > 16) pings.remove(0);
                    }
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

    private void removeGroupLocally(String groupId) {
        synchronized (messages) {
            pendingGroupSends.values().removeIf(groupId::equals);
            messages.removeConversation(groupId);
            roster.removeGroup(groupId);
        }
        receipts.forget(groupId);
    }

    private boolean currentGroupSend(String conversationId, String clientMessageId) {
        synchronized (messages) {
            return conversationId.equals(pendingGroupSends.get(clientMessageId)) && getGroup(conversationId) != null;
        }
    }

    private void acceptMessage(String conversationId, JsonObject message) {
        if (message == null || !message.has("id")) return;
        Message parsed = messageOf(message);
        boolean own = isSelf(parsed.senderId());
        boolean onScreen = conversationId.equals(selectedConversation);
        int bump = !own && !onScreen ? 1 : 0;
        boolean known;
        synchronized (messages) {
            if (!messages.append(conversationId, parsed)) return;
            known = roster.message(conversationId, parsed, bump);
        }
        if (!known) refreshUnknownConversation(conversationId, null);
        if (onScreen && !own) markRead(conversationId);
        if (!own && mentionsMe(parsed.text())) {
            notice(NoticeKind.MENTION, parsed.senderUsername(), parsed.text(), conversationId);
        } else if (!own && parsed.attachment() != null && parsed.attachment().isPoint()) {
            notice(NoticeKind.POINT, parsed.senderUsername(), parsed.text(), conversationId);
        } else if (!own && !onScreen) {
            notice(NoticeKind.MESSAGE, parsed.senderUsername(), parsed.text(), conversationId);
        }
    }

    private void refreshUnknownConversation(String conversationId, Post source) {
        requests.post(() -> {
            if (source != null && !source.isCurrent()) return;
            // A concurrent bootstrap may already have supplied the previously unknown chat.
            if (findConversation(conversationId) != null || getGroup(conversationId) != null) return;
            sync.refreshConversations();
            if (source == null || source.isCurrent()) sync.refreshGroups();
        });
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

    Group groupOf(JsonElement source, boolean withPreview, Map<String, ChatRoster.MemberPresence> players) {
        return MessengerPayloads.groupOf(source, withPreview, players, currentUser);
    }
}
