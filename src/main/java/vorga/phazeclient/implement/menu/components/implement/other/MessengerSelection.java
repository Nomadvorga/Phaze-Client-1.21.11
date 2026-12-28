package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.MessengerService;
import vorga.phazeclient.implement.messenger.model.Conversation;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.Group;
import vorga.phazeclient.implement.messenger.model.GroupMember;
import vorga.phazeclient.implement.messenger.model.Message;

import java.util.List;

/** Maintains one conversation target and an optional independent profile in its sidebar. */
final class MessengerSelection {
    private final MessengerService service;
    private final MessengerActions actions;
    private final Runnable finishNote;
    private Friend explicitProfile;
    private String friendId;
    private String conversationId;
    private String groupId;

    MessengerSelection(MessengerService service, MessengerActions actions, Runnable finishNote) {
        this.service = service;
        this.actions = actions;
        this.finishNote = finishNote;
    }

    Group group() { return service.getGroup(groupId); }
    boolean groupMissing() { return groupId != null && group() == null; }
    boolean hasProfile() { return explicitProfile != null; }
    boolean isFriendSelected(String id) { return id.equals(friendId); }
    boolean selected(String id) { return isFriendSelected(id) || id.equals(conversationId); }

    Conversation direct() {
        if (conversationId == null) return null;
        for (Conversation conversation : service.getConversations()) {
            if (conversationId.equals(conversation.id())) return conversation;
        }
        return null;
    }

    String openId() {
        if (groupId != null) return group() == null ? null : groupId;
        return direct() == null ? null : conversationId;
    }

    Friend profile() {
        if (explicitProfile != null) return explicitProfile;
        if (friendId != null) {
            for (Friend friend : service.getFriends()) {
                if (friendId.equals(friend.id())) return friend;
            }
        }
        Conversation conversation = direct();
        return conversation == null ? null
                : new Friend(conversation.participantId(), conversation.username(), 0L);
    }

    void selectProfile(String id, String username) {
        if (MessengerService.isAdmin(id)) return;
        clearProfile();
        explicitProfile = new Friend(id, username, 0L);
        friendId = id;
    }

    void clearProfile() {
        finishNote.run();
        actions.profile.detach();
        actions.feedback.detach();
        actions.navigation.detach();
        actions.disarm();
        explicitProfile = null;
        friendId = null;
    }

    void selectGroup(String id) {
        actions.group.detach();
        clearProfile();
        conversationId = null;
        groupId = id;
    }

    void selectDirect(String id, String userId, String username) {
        actions.group.detach();
        clearProfile();
        conversationId = id;
        groupId = null;
        friendId = userId;
        if (username != null && !MessengerService.isAdmin(userId)) {
            explicitProfile = new Friend(userId, username, 0L);
        }
    }

    void close() {
        actions.detachAll();
        clearProfile();
        conversationId = null;
        groupId = null;
    }

    void collectMentions(MessengerMentions menu) {
        if (groupId != null) {
            Group group = group();
            if (group == null) return;
            // Stable online-first order without copying and sorting all members for each keystroke.
            for (int pass = 0; pass < 2; pass++) {
                for (GroupMember member : group.members()) {
                    if (service.isUserOnline(member.id()) == (pass == 0) && menu.offer(member.id(), member.username())) return;
                }
            }
        } else if (conversationId != null) {
            Conversation direct = direct();
            if (direct != null) menu.offer(direct.participantId(), direct.username());
        } else {
            List<Message> recent = service.getGlobalMessages();
            for (int i = recent.size() - 1; i >= 0; i--) {
                Message message = recent.get(i);
                if (menu.offer(message.senderId(), message.senderUsername())) return;
            }
            for (Friend friend : service.getFriends()) {
                if (menu.offer(friend.id(), friend.username())) return;
            }
        }
    }
}
