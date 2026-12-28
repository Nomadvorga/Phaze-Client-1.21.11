package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.MessengerService;

import java.util.List;

/** Maintains one conversation target and an optional independent profile in its sidebar. */
final class MessengerSelection {
    private final MessengerService service;
    private final MessengerActions actions;
    private final Runnable finishNote;
    private MessengerService.Friend explicitProfile;
    private String friendId;
    private String conversationId;
    private String groupId;

    MessengerSelection(MessengerService service, MessengerActions actions, Runnable finishNote) {
        this.service = service;
        this.actions = actions;
        this.finishNote = finishNote;
    }

    MessengerService.Group group() { return service.getGroup(groupId); }
    boolean groupMissing() { return groupId != null && group() == null; }
    boolean hasProfile() { return explicitProfile != null; }
    boolean isFriendSelected(String id) { return id.equals(friendId); }
    boolean selected(String id) { return isFriendSelected(id) || id.equals(conversationId); }

    MessengerService.Conversation direct() {
        if (conversationId == null) return null;
        for (MessengerService.Conversation conversation : service.getConversations()) {
            if (conversationId.equals(conversation.id())) return conversation;
        }
        return null;
    }

    String openId() {
        if (groupId != null) return group() == null ? null : groupId;
        return direct() == null ? null : conversationId;
    }

    MessengerService.Friend profile() {
        if (explicitProfile != null) return explicitProfile;
        if (friendId != null) {
            for (MessengerService.Friend friend : service.getFriends()) {
                if (friendId.equals(friend.id())) return friend;
            }
        }
        MessengerService.Conversation conversation = direct();
        return conversation == null ? null
                : new MessengerService.Friend(conversation.participantId(), conversation.username(), 0L);
    }

    void selectProfile(String id, String username) {
        if (MessengerService.isAdmin(id)) return;
        clearProfile();
        explicitProfile = new MessengerService.Friend(id, username, 0L);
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
            explicitProfile = new MessengerService.Friend(userId, username, 0L);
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
            MessengerService.Group group = group();
            if (group == null) return;
            // Stable online-first order without copying and sorting all members for each keystroke.
            for (int pass = 0; pass < 2; pass++) {
                for (MessengerService.GroupMember member : group.members()) {
                    if (service.isUserOnline(member.id()) == (pass == 0) && menu.offer(member.id(), member.username())) return;
                }
            }
        } else if (conversationId != null) {
            MessengerService.Conversation direct = direct();
            if (direct != null) menu.offer(direct.participantId(), direct.username());
        } else {
            List<MessengerService.Message> recent = service.getGlobalMessages();
            for (int i = recent.size() - 1; i >= 0; i--) {
                MessengerService.Message message = recent.get(i);
                if (menu.offer(message.senderId(), message.senderUsername())) return;
            }
            for (MessengerService.Friend friend : service.getFriends()) {
                if (menu.offer(friend.id(), friend.username())) return;
            }
        }
    }
}
