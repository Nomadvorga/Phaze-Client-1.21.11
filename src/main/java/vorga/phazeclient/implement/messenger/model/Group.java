package vorga.phazeclient.implement.messenger.model;

import java.util.List;

public record Group(String id, String name, String ownerId, List<GroupMember> members,
                    String lastSender, String lastText, long lastCreatedAt, int unreadCount) {
    public Group {
        members = List.copyOf(members);
    }

    public GroupMember member(String userId) {
        for (GroupMember member : members) if (member.id().equals(userId)) return member;
        return null;
    }
}
