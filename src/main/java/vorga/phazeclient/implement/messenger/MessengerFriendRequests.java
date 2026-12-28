package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import vorga.phazeclient.base.util.MessengerService.Friend;
import vorga.phazeclient.base.util.MessengerService.FriendRequest;
import vorga.phazeclient.implement.messenger.MessengerSession.HttpResult;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static vorga.phazeclient.base.util.MessengerService.FRIEND_REQUEST_SELF;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.friendOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.onlineOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.requestOf;
import static vorga.phazeclient.implement.messenger.MessengerPayloads.stringField;
import static vorga.phazeclient.implement.messenger.MessengerRequests.complete;
import static vorga.phazeclient.implement.messenger.MessengerSession.parseError;

/** Friend requests share the HTTP worker with other actions. SSE can resolve a request between HTTP calls. */
public final class MessengerFriendRequests {
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerSync sync;
    private final ChatRoster roster;
    private final Predicate<String> self;
    private final Consumer<String> status;
    private final Consumer<List<String>> preload;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    private final Set<String> sending = ConcurrentHashMap.newKeySet();

    public MessengerFriendRequests(MessengerSession session, MessengerRequests requests, MessengerSync sync,
                                   ChatRoster roster, Predicate<String> self, Consumer<String> status,
                                   Consumer<List<String>> preload) {
        this.session = session;
        this.requests = requests;
        this.sync = sync;
        this.roster = roster;
        this.self = self;
        this.status = status;
        this.preload = preload;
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
        List<String> names = new ArrayList<>();
        roster.incoming().forEach(request -> names.add(request.requesterUsername()));
        roster.outgoing().forEach(request -> names.add(request.targetUsername()));
        preload.accept(names);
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
            boolean success = sendSync(userId);
            if (success && !isFriend(userId)) refresh();
            return success;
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
        }, () -> sendSync(userId));
    }

    public boolean hasSent(String userId) {
        return userId != null && roster.hasOutgoing(userId);
    }

    private boolean sendSync(String userId) {
        if (self.test(userId)) {
            status.accept(FRIEND_REQUEST_SELF);
            return false;
        }
        for (FriendRequest incoming : roster.incoming()) {
            if (incoming.requesterId().equals(userId)) return acceptSync(incoming.id());
        }
        if (hasSent(userId)) {
            status.accept("Friend request pending");
            return true;
        }
        JsonObject body = new JsonObject();
        body.addProperty("targetUserId", userId);
        HttpResult result = session.request("POST", "/api/chat/friends/requests", body.toString());
        if (result.status() == 401) {
            if (!session.ensure()) return false;
            result = session.request("POST", "/api/chat/friends/requests", body.toString());
        }
        if (result.status() != 201 && result.status() != 200) {
            status.accept(parseError(result.body(), "Friend request failed"));
            return false;
        }
        String outcome = stringField(result.body(), "status");
        if ("already_friends".equals(outcome)) {
            sync.refreshFriends();
            status.accept("Friend added");
        } else {
            roster.sentRequest(userId);
            status.accept("pending".equals(outcome) ? "Friend request pending" : "Friend request sent");
        }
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
        HttpResult result = session.request("POST", "/api/chat/friends/accept", body.toString());
        if (result.status() != 200) {
            status.accept(parseError(result.body(), "Request failed"));
            return false;
        }
        status.accept("Friend added");
        JsonObject friend = JsonParser.parseString(result.body()).getAsJsonObject().getAsJsonObject("friend");
        if (friend != null) friendAdded(friendOf(friend), onlineOf(friend));
        roster.removeRequest(requestId);
        return true;
    }

    public void decline(long requestId, Consumer<Boolean> completion) {
        resolve(requestId, "decline", completion);
    }

    private void resolve(long requestId, String action, Consumer<Boolean> completion) {
        requests.submit("Request failed", completion, () -> {
            JsonObject body = new JsonObject();
            body.addProperty("requestId", requestId);
            HttpResult result = session.request("POST", "/api/chat/friends/" + action, body.toString());
            if (result.status() != 200) {
                status.accept(parseError(result.body(), "Request failed"));
                return false;
            }
            if ("decline".equals(action)) status.accept("Friend request declined");
            roster.removeRequest(requestId);
            return true;
        });
    }

    /** Apply the event first, then let the facade notify the listener about a new incoming request. */
    public FriendRequest onRequestEvent(JsonObject event) {
        if (event.has("removedId")) {
            long id = event.get("removedId").getAsLong();
            boolean known = roster.incoming().stream().anyMatch(request -> request.id() == id)
                    || roster.outgoing().stream().anyMatch(request -> request.id() == id);
            roster.removeRequest(id);
            // The event can beat both the send acknowledgement and the first list containing its ID.
            // Decide on the HTTP worker, after the current send has recorded its target.
            if (!known) requests.post(() -> {
                if (roster.hasUnlistedOutgoing() && session.ensure()) refresh();
            });
            return null;
        }
        FriendRequest pushed = event.has("request") && event.get("request").isJsonObject()
                ? requestOf(event.getAsJsonObject("request")) : null;
        if (pushed == null) {
            requests.post(this::refresh);
            return null;
        }
        roster.addRequest(pushed);
        preload.accept(List.of(pushed.requesterUsername()));
        return pushed;
    }

    public void friendAdded(Friend friend, boolean online) {
        roster.addFriend(friend, online);
    }
}
