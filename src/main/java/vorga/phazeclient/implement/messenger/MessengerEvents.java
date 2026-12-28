package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerStream.Subscription;
import vorga.phazeclient.implement.messenger.model.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.MessengerPayloads.*;
import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/** Apply each SSE transition once. Journal replay never calls the listener or the avatar adapter. */
final class MessengerEvents implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final ChatRoster roster;
    private final MessengerDelivery delivery;
    private final MessengerConversations conversations;
    private final MessengerFriendRequests friends;
    private final MessengerGroups groups;
    private final MessengerAvatars avatars;
    private final Supplier<ChatUser> currentUser;
    private final CopyOnWriteArrayList<Ping> pings = new CopyOnWriteArrayList<>();
    private volatile Consumer<Notice> listener;
    private volatile boolean closed;

    MessengerEvents(ChatRoster roster, MessengerDelivery delivery, MessengerConversations conversations,
                    MessengerFriendRequests friends, MessengerGroups groups, MessengerAvatars avatars,
                    Supplier<ChatUser> currentUser) {
        this.roster = roster;
        this.delivery = delivery;
        this.conversations = conversations;
        this.friends = friends;
        this.groups = groups;
        this.avatars = avatars;
        this.currentUser = currentUser;
    }

    synchronized void listen(Consumer<Notice> listener) {
        if (!closed) this.listener = listener;
    }

    @Override public synchronized void close() {
        closed = true;
        listener = null;
        pings.clear();
    }

    List<Ping> activePings() {
        long now = System.currentTimeMillis();
        pings.removeIf(ping -> now > ping.expiresAt());
        return pings;
    }

    // Parse before taking the publication lock. External callbacks must run after releasing it:
    // a slow listener must never prevent shutdown, a new login or an idle timeout.
    void handle(Subscription source, String event, String data) {
        if (closed) return;
        try {
            JsonObject root = JsonParser.parseString(data).getAsJsonObject();
            Effects effects = new Effects();
            if (source == null) apply(event, root, effects);
            else if (!source.publish(() -> apply(event, root, effects))) return;
            if (effects.preload != null && active(source)) effects.preload.run();
            Consumer<Notice> target = listener;
            if (effects.notice != null && target != null && active(source)) {
                try {
                    target.accept(effects.notice);
                } catch (RuntimeException failure) {
                    LOG.debug("Messenger notice listener failed", failure);
                }
            }
        } catch (RuntimeException malformed) {
            LOG.debug("Ignoring malformed messenger event {}", event, malformed);
        }
    }

    private boolean active(Subscription source) {
        return !closed && (source == null || source.current());
    }

    private static final class Effects {
        Runnable preload;
        Notice notice;
    }

    private void apply(String event, JsonObject root, Effects effects) {
        switch (event) {
            case "message" -> effects.notice = acceptMessage(root.get("conversationId").getAsString(),
                    root.getAsJsonObject("message"));
            case "message_update" -> delivery.onUpdate(root.get("conversationId").getAsString(),
                    root.getAsJsonObject("message"));
            case "message_delete" -> delivery.onDelete(root.get("conversationId").getAsString(),
                    root.get("messageId").getAsLong());
            case "presence" -> {
                String id = root.get("userId").getAsString();
                boolean online = root.get("online").getAsBoolean();
                ChatRoster.Presence previous = roster.presence(id);
                roster.setPresence(id, online, serverOf(root));
                ChatUser self = currentUser.get();
                if (online && (previous == null || !previous.online()) && (self == null || !self.matches(id))) {
                    for (Friend friend : roster.friends()) {
                        if (friend.id().equals(id)) {
                            effects.notice = new Notice(NoticeKind.FRIEND_ONLINE, friend.username(), null, null, null);
                            break;
                        }
                    }
                }
            }
            case "friend" -> {
                JsonObject user = root.getAsJsonObject("user");
                String id = user.get("id").getAsString();
                if ("added".equals(root.get("action").getAsString())) {
                    String name = usernameOf(user);
                    friends.friendAdded(new Friend(id, name, System.currentTimeMillis()), onlineOf(root));
                    effects.preload = () -> avatars.submit(List.of(name));
                } else if ("removed".equals(root.get("action").getAsString())) {
                    friends.onFriendRemoved(id);
                }
            }
            case "friend_request" -> {
                FriendRequest pushed = friends.onRequestEvent(root);
                if (pushed != null) {
                    String name = pushed.requesterUsername();
                    effects.preload = () -> avatars.submit(List.of(name));
                    effects.notice = new Notice(NoticeKind.FRIEND_REQUEST, name, null, null, null);
                }
            }
            case "block" -> {
                String id = root.get("userId").getAsString();
                boolean blocked = root.get("blocked").getAsBoolean();
                roster.setBlockedBy(id, blocked);
                if (blocked) roster.removeFriend(id);
            }
            case "read" -> roster.clearUnread(root.get("conversationId").getAsString());
            case "group" -> {
                if ("removed".equals(root.get("action").getAsString())) {
                    groups.removeLocally(root.get("groupId").getAsString());
                    return;
                }
                Map<String, ChatRoster.MemberPresence> members = new HashMap<>();
                Group group = groupOf(root.get("group"), false, members, currentUser.get());
                roster.upsertGroup(group, members);
                effects.preload = () -> avatars.group(group);
            }
            case "group_invite" -> {
                if (root.has("removedId")) {
                    roster.removeInvite(root.get("removedId").getAsLong());
                } else if (root.has("invite") && root.get("invite").isJsonObject()) {
                    GroupInvite invite = inviteOf(root.getAsJsonObject("invite"));
                    if (roster.addInvite(invite)) {
                        effects.notice = new Notice(NoticeKind.GROUP_INVITE, invite.inviterUsername(),
                                invite.groupName(), invite.groupId(), null);
                    }
                } else {
                    groups.refreshInvites();
                }
            }
            case "ping" -> {
                // The server sends an empty ping as its stream keepalive.
                if (root.isEmpty()) return;
                Ping ping = pingOf(root);
                synchronized (this) {
                    if (closed) return;
                    pings.removeIf(existing -> existing.userId().equals(ping.userId()));
                    pings.add(ping);
                    while (pings.size() > 16) pings.remove(0);
                }
                if (ChatUser.isAdmin(ping.userId())) {
                    effects.notice = new Notice(NoticeKind.PING, ping.username(), ping.label(), null, ping);
                }
            }
        }
    }

    private Notice acceptMessage(String id, JsonObject object) {
        if (object == null || !object.has("id")) return null;
        Message message = messageOf(object);
        ChatUser self = currentUser.get();
        boolean own = self != null && self.matches(message.senderId());
        boolean global = GLOBAL_CONVERSATION_ID.equals(id);
        boolean onScreen = id.equals(conversations.selected());
        int unread = !global && !own && !onScreen ? 1 : 0;
        if (!delivery.receive(id, message, unread) || own) return null;
        if (!global && onScreen) conversations.markRead(id);
        NoticeKind kind;
        if (self != null && self.mentionedIn(message.text())) kind = NoticeKind.MENTION;
        else if (!global && message.attachment() != null && message.attachment().isPoint()) kind = NoticeKind.POINT;
        else if (!global && !onScreen) kind = NoticeKind.MESSAGE;
        else return null;
        return new Notice(kind, message.senderUsername(), message.text(), id, null);
    }
}
