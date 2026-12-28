package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.implement.messenger.model.Friend;
import vorga.phazeclient.implement.messenger.model.FriendRequest;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;
import vorga.phazeclient.implement.messenger.MessengerSession.Post;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static vorga.phazeclient.implement.messenger.MessengerPayloads.friendOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.onlineOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.requestOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.stringField;
import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;
import static vorga.phazeclient.implement.messenger.MessengerSession.parseError;

/** Friend requests share the HTTP worker with other actions. SSE can resolve a request between HTTP calls. */
public final class MessengerFriendRequests {
    public static final String FRIEND_REQUEST_SELF = "friend_request_self";
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerSync sync;
    private final ChatRoster roster;
    private final Predicate<String> self;
    private final Consumer<String> status;
    private final MessengerAvatars avatars;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private final Set<String> sending = ConcurrentHashMap.newKeySet();

    MessengerFriendRequests(MessengerSession session, MessengerRequests requests, MessengerSync sync,
                            ChatRoster roster, Predicate<String> self, Consumer<String> status,
                            MessengerAvatars avatars) {
        this.session = session;
        this.requests = requests;
        this.sync = sync;
        this.roster = roster;
        this.self = self;
        this.status = status;
        this.avatars = avatars;
    }

    public boolean isFriend(String userId) {
        if (userId == null) return false;
        for (Friend friend : roster.friends()) if (friend.id().equals(userId)) return true;
        return false;
    }

    public void refreshAsync() {
        if (!refreshing.compareAndSet(false, true)) return;
        if (!requests.post(() -> {
            try {
                if (session.ensure()) refresh();
            } finally {
                refreshing.set(false);
            }
        })) refreshing.set(false);
    }

    public boolean refresh() {
        if (!sync.refreshRequests()) return false;
        avatars.requests();
        return true;
    }

    public void addByUsername(String username, Consumer<Boolean> completion) {
        if (username == null || username.isBlank()) {
            complete(completion, false);
            return;
        }
        requests.submit("Friend request failed", completion, () -> {
            HttpResult lookup = session.request("GET", "/api/chat/users/lookup?username="
                    + URLEncoder.encode(username.trim(), StandardCharsets.UTF_8), null);
            if (lookup.status() != 200) {
                status.accept(parseError(lookup.body(), "Player not found"));
                return false;
            }
            JsonObject user = JsonParser.parseString(lookup.body()).getAsJsonObject().getAsJsonObject("user");
            String userId = user.get("id").getAsString();
            return sendSync(userId, true);
        });
    }

    public void send(String userId, Consumer<Boolean> completion) {
        if (userId == null || userId.isBlank() || !sending.add(userId)) {
            complete(completion, false);
            return;
        }
        requests.submit("Friend request failed", success -> {
            sending.remove(userId);
            complete(completion, success);
        }, () -> sendSync(userId, false));
    }

    public boolean hasSent(String userId) {
        return userId != null && roster.hasOutgoing(userId);
    }

    private boolean sendSync(String userId, boolean refreshPending) {
        if (self.test(userId)) {
            status.accept(FRIEND_REQUEST_SELF);
            return false;
        }
        for (FriendRequest incoming : roster.incoming()) {
            if (incoming.requesterId().equals(userId)) return acceptSync(incoming.id());
        }
        if (hasSent(userId)) {
            status.accept("Friend request pending");
            if (refreshPending) refresh();
            return true;
        }
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        String path = "/api/chat/friends/requests";
        Post first = session.post(path, body.toString());
        // Only a definitive rejection of the current login permits the legacy one-time retry.
        if (first.expiredLogin() && !session.ensure()) return false;
        Post post = first.expiredLogin() ? session.post(path, body.toString()) : first;
        if (post.result().status() != 201 && post.result().status() != 200) {
            post.reportFailure("Friend request failed");
            return false;
        }
        String outcome = stringField(post.result().body(), "status");
        if ("already_friends".equals(outcome)) {
            if (post.isCurrent()) sync.refreshFriends();
            post.apply(() -> status.accept("Friend added"));
        } else {
            post.apply(() -> {
                roster.sentRequest(userId);
                status.accept("pending".equals(outcome) ? "Friend request pending" : "Friend request sent");
            });
        }
        if (refreshPending && post.isCurrent() && !isFriend(userId)) refresh();
        return true;
    }

    public void cancel(long requestId, Consumer<Boolean> completion) {
        resolve(requestId, "cancel", completion);
    }

    public void accept(long requestId) {
        requests.post(() -> {
            if (session.ensure()) acceptSync(requestId);
        });
    }

    private boolean acceptSync(long requestId) {
        JsonObject body = new JsonObject();
        body.addProperty("requestId", requestId);
        Post post = session.post("/api/chat/friends/accept", body.toString());
        if (post.result().status() != 200) {
            post.reportFailure("Request failed");
            return false;
        }
        record Accepted(Friend friend, boolean online) {}
        Accepted accepted = post.decode("Request failed", root -> {
            JsonObject row = root.getAsJsonObject("friend");
            return row == null ? new Accepted(null, false) : new Accepted(friendOf(row), onlineOf(row));
        });
        if (accepted == null) return false;
        post.apply(() -> {
            status.accept("Friend added");
            if (accepted.friend() != null) friendAdded(accepted.friend(), accepted.online());
            roster.removeRequest(requestId);
        });
        return true;
    }

    public void decline(long requestId, Consumer<Boolean> completion) {
        resolve(requestId, "decline", completion);
    }

    private void resolve(long requestId, String action, Consumer<Boolean> completion) {
        requests.submit("Request failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("requestId", requestId);
            Post post = session.post("/api/chat/friends/" + action, body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Request failed");
                return false;
            }
            post.apply(() -> {
                if ("decline".equals(action)) status.accept("Friend request declined");
                roster.removeRequest(requestId);
            });
            return true;
        });
    }

    public void blockUser(String userId) {
        if (userId == null || userId.isBlank()) return;
        requests.post(() -> {
            if (!session.ensure()) return;
            JsonObject body = new JsonObject();
            body.addProperty("targetUserId", userId);
            Post post = session.post("/api/chat/friends/block", body.toString());
            if (post.result().status() != 200) {
                post.reportFailure("Block failed");
                return;
            }
            if (post.apply(() -> {
                status.accept("User blocked");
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
                status.accept("User unblocked");
                roster.unblock(userId);
            });
            return true;
        });
    }

    void onFriendRemoved(String userId) {
        roster.removeFriend(userId);
        // The event can arrive during bootstrap, before the direct chat is published.
        // Recheck on the serial worker. A local remove may already have reconciled it.
        requests.postCurrent(() -> {
            if (roster.conversations().stream().anyMatch(row -> userId.equals(row.participantId()))) {
                MessengerSync.refreshPart("conversations", sync::refreshConversations);
            }
        });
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
                status.accept("Friend removed");
                roster.removeFriend(userId);
            })) MessengerSync.refreshPart("conversations", sync::refreshConversations);
            return true;
        });
    }

    /** Return only new requests for notification after the roster change is published. */
    public FriendRequest onRequestEvent(JsonObject event) {
        if (event.has("removedId")) {
            long id = event.get("removedId").getAsLong();
            boolean known = roster.incoming().stream().anyMatch(request -> request.id() == id)
                    || roster.outgoing().stream().anyMatch(request -> request.id() == id);
            roster.removeRequest(id);
            // The event can beat both the send acknowledgement and the first list containing its ID.
            // Decide on the HTTP worker, after the current send has recorded its target.
            if (!known) requests.postCurrent(() -> {
                if (roster.hasUnlistedOutgoing() && session.ensure()) refresh();
            });
            return null;
        }
        FriendRequest pushed = event.has("request") && event.get("request").isJsonObject()
                ? requestOf(event.getAsJsonObject("request")) : null;
        if (pushed == null) {
            requests.postCurrent(this::refresh);
            return null;
        }
        return roster.addRequest(pushed) ? pushed : null;
    }

    public void friendAdded(Friend friend, boolean online) {
        roster.addFriend(friend, online);
    }
}
