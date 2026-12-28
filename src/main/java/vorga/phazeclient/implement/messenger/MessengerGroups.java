package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.MessengerSession.Post;
import vorga.phazeclient.implement.messenger.model.Group;

import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;

/** Serializes group mutations and reconciles ambiguous acknowledgements through a read. */
public final class MessengerGroups {
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerSync sync;
    private final ChatRoster roster;
    private final Consumer<String> status;
    private final Consumer<String> removed;

    public MessengerGroups(MessengerSession session, MessengerRequests requests, MessengerSync sync,
                           ChatRoster roster, Consumer<String> status, Consumer<String> removed) {
        this.session = session;
        this.requests = requests;
        this.sync = sync;
        this.roster = roster;
        this.status = status;
        this.removed = removed;
    }

    void removeLocally(String groupId) {
        removed.accept(groupId);
    }

    void refreshInvites() {
        requests.postCurrent(sync::refreshGroups);
    }

    public void createGroup(String name, Collection<String> inviteIds, Consumer<String> completion) {
        requests.submit("Group failed", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("name", name == null ? "" : name.trim());
            JsonArray invites = new JsonArray();
            for (String id : inviteIds) invites.add(id);
            body.add("inviteUserIds", invites);
            Post post = session.post("/api/chat/groups", body.toString());
            return acknowledgedGroup(post, 201, null);
        });
    }

    private String acknowledgedGroup(Post post, int expected, Long inviteId) {
        if (post.result().status() != expected) {
            groupFailure(post);
            return null;
        }
        Group group = post.decode("Group failed", root -> MessengerPayloads.groupOf(root.get("group"), false, null, null));
        if (group == null) {
            reconcileGroups(post);
            return null;
        }
        if (!post.apply(() -> {
            roster.upsertGroup(group, Map.of());
            if (inviteId != null) roster.removeInvite(inviteId);
            status.accept("Online");
        })) return null;
        if (inviteId != null && post.isCurrent()) sync.loadMessages(group.id());
        return post.isCurrent() ? group.id() : null;
    }

    private void groupFailure(Post post) {
        post.reportFailure("Group failed");
        int code = post.result().status();
        if (code >= 500 || code == 408) reconcileGroups(post);
    }

    // The server may already have acted. Re-read membership and invitations without repeating the POST.
    private void reconcileGroups(Post post) {
        requests.post(() -> {
            if (post.isCurrent()) sync.refreshGroups();
        });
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
        groupAction(groupId, "leave", new JsonObject(), completion);
    }

    public void deleteGroup(String groupId, Consumer<Boolean> completion) {
        groupAction(groupId, "delete", new JsonObject(), completion);
    }

    private void groupAction(String groupId, String action, JsonObject body, Consumer<Boolean> completion) {
        if (groupId == null || !groupId.matches("[0-9a-f]{32}")) {
            if (completion != null) completion.accept(false);
            return;
        }
        requests.submit("Group failed", completion, () -> {
            Post post = session.post("/api/chat/groups/" + groupId + "/" + action, body.toString());
            if (post.result().status() != 200 && post.result().status() != 201) {
                groupFailure(post);
                return false;
            }
            post.apply(() -> {
                if ("leave".equals(action) || "delete".equals(action)) removeLocally(groupId);
                status.accept("Online");
            });
            return true;
        });
    }

    public void acceptGroupInvite(long inviteId, Consumer<String> completion) {
        requests.submit("Group failed", completion, null, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("inviteId", inviteId);
            Post post = session.post("/api/chat/groups/invites/accept", body.toString());
            return acknowledgedGroup(post, 200, inviteId);
        });
    }

    public void declineGroupInvite(long inviteId, Consumer<Boolean> completion) {
        requests.submit("Group failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("inviteId", inviteId);
            Post post = session.post("/api/chat/groups/invites/decline", body.toString());
            if (post.result().status() != 200) {
                groupFailure(post);
                return false;
            }
            post.apply(() -> roster.removeInvite(inviteId));
            return true;
        });
    }

}
