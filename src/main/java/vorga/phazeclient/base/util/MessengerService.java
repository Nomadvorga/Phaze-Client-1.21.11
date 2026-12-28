package vorga.phazeclient.base.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.ChatRoster;
import vorga.phazeclient.implement.messenger.MessengerCoordinator;
import vorga.phazeclient.implement.messenger.MessengerFriendRequests;
import vorga.phazeclient.implement.messenger.MessengerPayloads;
import vorga.phazeclient.implement.messenger.MessengerSession;
import vorga.phazeclient.implement.messenger.MessengerStream;
import vorga.phazeclient.implement.messenger.model.*;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Stable client facade. Workers and wire handling live in implement.messenger. */
public final class MessengerService {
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
    public static final String ADMIN_USER_ID = ChatUser.ADMIN_USER_ID;

    public static boolean isAdmin(String userId) {
        return ChatUser.isAdmin(userId);
    }

    public static final String GLOBAL_CONVERSATION_ID = Conversation.GLOBAL_CONVERSATION_ID;

    private final ChatRoster roster = new ChatRoster();
    private final MessengerCoordinator messenger;
    private final IntSupplier onlineCount;
    private volatile ChatUser currentUser;

    private MessengerService() {
        this(MessengerPlatform.client(), MessengerStream.Timing.DEFAULT);
    }

    MessengerService(MessengerSession.Transport transport, Supplier<MessengerSession.Account> account,
                     Consumer<Iterable<String>> preload, MessengerStream.Timing timing) {
        this(new MessengerPlatform(transport, account, preload, () -> 0), timing);
    }

    MessengerService(MessengerPlatform platform, MessengerStream.Timing timing) {
        onlineCount = platform.onlineCount();
        messenger = new MessengerCoordinator(platform.transport(), platform.account(), platform.preload(),
                timing, roster, () -> currentUser, user -> currentUser = user);
    }

    public void start() {
        messenger.start();
    }

    public void stop() {
        messenger.close();
    }

    public void setNoticeListener(Consumer<Notice> listener) {
        messenger.listen(listener);
    }

    public String getStatus() {
        return messenger.status();
    }

    public long getStatusChangedAt() {
        return messenger.statusChangedAt();
    }

    public boolean isConnected() {
        return messenger.connected();
    }

    public boolean isSynchronizing() {
        return messenger.synchronizing();
    }

    public void clearError() {
        messenger.clearError();
    }

    public void reportBlocked(String code) {
        messenger.setStatus(code);
    }

    public List<Conversation> getConversations() {
        return roster.conversations();
    }

    public List<Friend> getFriends() {
        ChatUser self = currentUser;
        return roster.friendsOnlineFirst(self == null ? null : self.id(), messenger.subscribed());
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
        return roster.group(groupId);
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
        messenger.friends().refreshAsync();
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
        return messenger.friends().isFriend(userId);
    }

    public ChatUser getCurrentUser() {
        return currentUser;
    }

    public int getOnlineCount() {
        return onlineCount.getAsInt();
    }

    public boolean isUserOnline(String userId) {
        if (userId == null || userId.isBlank()) return false;
        if (isSelf(userId)) return messenger.subscribed();
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && info.online();
    }

    public ServerInfo getServer(String userId) {
        if (userId == null || userId.isBlank()) return null;
        ChatRoster.Presence info = roster.presence(userId);
        return info != null && (isSelf(userId) ? messenger.subscribed() : info.online()) ? info.server() : null;
    }

    public boolean isSharingServer() {
        return messenger.privacy().sharing();
    }

    public List<Message> getMessages(String conversationId) {
        return messenger.messages().get(conversationId);
    }

    public List<Message> getGlobalMessages() {
        return messenger.messages().get(GLOBAL_CONVERSATION_ID);
    }

    public Set<String> getTeammates() {
        return messenger.teammates().names();
    }

    public List<Ping> getActivePings() {
        return messenger.activePings();
    }

    public void sendGlobal(String text) {
        sendGlobal(text, null);
    }

    public void sendGlobal(String text, Consumer<Boolean> completion) {
        sendWithAttachment(GLOBAL_CONVERSATION_ID, text, null, completion);
    }

    public String getSelectedConversation() {
        return messenger.conversations().selected();
    }

    public void selectConversation(String conversationId) {
        messenger.conversations().select(conversationId);
    }

    public void markRead(String conversationId) {
        messenger.conversations().markRead(conversationId);
    }

    public void send(String conversationId, String text) {
        send(conversationId, text, null);
    }

    public void send(String conversationId, String text, Consumer<Boolean> completion) {
        sendWithAttachment(conversationId, text, null, completion);
    }

    public void sendWithAttachment(String conversationId, String text, JsonObject attachment, Consumer<Boolean> completion) {
        messenger.delivery().send(conversationId, text, attachment, completion);
    }

    public void editPoint(String conversationId, long messageId, String text, JsonObject attachment, Consumer<Boolean> completion) {
        messenger.delivery().editPoint(conversationId, messageId, text, attachment, completion);
    }

    public void deletePoint(String conversationId, long messageId, Consumer<Boolean> completion) {
        messenger.delivery().deletePoint(conversationId, messageId, completion);
    }

    public int messagesVersion() {
        return messenger.messages().version();
    }

    public List<SharedPoint> sharedPoints() {
        return messenger.messages().sharedPoints();
    }

    public boolean mentionsMe(String text) {
        ChatUser me = currentUser;
        return me != null && me.mentionedIn(text);
    }

    public void addFriendByUsername(String username) {
        addFriendByUsername(username, null);
    }

    public void addFriendByUsername(String username, Consumer<Boolean> completion) {
        messenger.friends().addByUsername(username, completion);
    }

    public void sendFriendRequest(String userId, Consumer<Boolean> completion) {
        messenger.friends().send(userId, completion);
    }

    public boolean hasSentFriendRequest(String userId) {
        return messenger.friends().hasSent(userId);
    }

    public boolean isSelf(String userId) {
        ChatUser me = currentUser;
        return me != null && me.matches(userId);
    }

    public void cancelFriendRequest(long requestId, Consumer<Boolean> completion) {
        messenger.friends().cancel(requestId, completion);
    }

    public void openConversation(String participantId, Consumer<String> completion) {
        messenger.conversations().openConversation(participantId, completion);
    }

    public void blockUser(String userId) {
        messenger.friends().blockUser(userId);
    }

    public void unblockUser(String userId, Consumer<Boolean> completion) {
        messenger.friends().unblockUser(userId, completion);
    }

    public void acceptFriendRequest(long requestId) {
        messenger.friends().accept(requestId);
    }

    public void declineFriendRequest(long requestId, Consumer<Boolean> completion) {
        messenger.friends().decline(requestId, completion);
    }

    public void removeFriend(String userId, Consumer<Boolean> completion) {
        messenger.friends().removeFriend(userId, completion);
    }

    public void createGroup(String name, Collection<String> inviteIds, Consumer<String> completion) {
        messenger.groups().createGroup(name, inviteIds, completion);
    }

    public void renameGroup(String groupId, String name, Consumer<Boolean> completion) {
        messenger.groups().renameGroup(groupId, name, completion);
    }

    public void inviteToGroup(String groupId, String userId, Consumer<Boolean> completion) {
        messenger.groups().inviteToGroup(groupId, userId, completion);
    }

    public void kickFromGroup(String groupId, String userId, Consumer<Boolean> completion) {
        messenger.groups().kickFromGroup(groupId, userId, completion);
    }

    public void setGroupRole(String groupId, String userId, String role, Consumer<Boolean> completion) {
        messenger.groups().setGroupRole(groupId, userId, role, completion);
    }

    public void leaveGroup(String groupId, Consumer<Boolean> completion) {
        messenger.groups().leaveGroup(groupId, completion);
    }

    public void deleteGroup(String groupId, Consumer<Boolean> completion) {
        messenger.groups().deleteGroup(groupId, completion);
    }

    public void acceptGroupInvite(long inviteId, Consumer<String> completion) {
        messenger.groups().acceptGroupInvite(inviteId, completion);
    }

    public void declineGroupInvite(long inviteId, Consumer<Boolean> completion) {
        messenger.groups().declineGroupInvite(inviteId, completion);
    }

    public void setShareServer(boolean share, Consumer<Boolean> completion) {
        messenger.privacy().setShareServer(share, completion);
    }

    public void refreshTeammatesAsync() {
        if (roster.groups().isEmpty()) messenger.teammates().clear();
        else messenger.teammates().refresh();
    }

    public void clearTeammates() {
        messenger.teammates().clear();
    }

    public void sendPing(String serverKey, String dimension, int x, int y, int z) {
        messenger.sendPing(serverKey, dimension, x, y, z);
    }

    boolean bootstrap() {
        return messenger.bootstrap();
    }

    private boolean ensureSessionSync() {
        return messenger.ensureSession();
    }

    void handleEvent(String event, String data) {
        messenger.handleEvent(event, data);
    }

    Group groupOf(JsonElement source, boolean withPreview, Map<String, ChatRoster.MemberPresence> players) {
        return MessengerPayloads.groupOf(source, withPreview, players, currentUser);
    }
}
