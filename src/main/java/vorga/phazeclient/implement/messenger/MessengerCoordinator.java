package vorga.phazeclient.implement.messenger;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.messenger.model.ChatUser;
import vorga.phazeclient.implement.messenger.model.Notice;
import vorga.phazeclient.implement.messenger.model.Ping;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns one messenger lifetime. All client-specific inputs are supplied by the composition root. */
public final class MessengerCoordinator implements AutoCloseable {
    private final ChatRoster roster;
    private final Consumer<ChatUser> userChanged;
    private final MessageStore messages = new MessageStore();
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerStream stream;
    private final MessengerLoader loader;
    private final MessengerConversations conversations;
    private final MessengerDelivery delivery;
    private final MessengerFriendRequests friends;
    private final MessengerGroups groups;
    private final MessengerPrivacy privacy;
    private final MessengerTeammates teammates;
    private final MessengerEvents events;
    private boolean started;
    private volatile boolean stopped;
    private volatile String status = "Offline";
    private volatile long statusChangedAt;

    public MessengerCoordinator(MessengerSession.Transport transport, Supplier<MessengerSession.Account> account,
                                Consumer<Iterable<String>> preload, MessengerStream.Timing timing, ChatRoster roster,
                                Supplier<ChatUser> currentUser, Consumer<ChatUser> userChanged) {
        this.roster = roster;
        this.userChanged = userChanged;
        session = new MessengerSession(transport, account, this::setStatus, userChanged);
        requests = new MessengerRequests(session, this::setStatus);
        privacy = new MessengerPrivacy(session, requests);
        teammates = new MessengerTeammates(session, requests);
        MessengerAvatars avatars = new MessengerAvatars(preload, roster, messages);
        MessengerSync sync = new MessengerSync(session, roster, messages, privacy, currentUser, this::setStatus,
                requests, this::selectedConversation, this::removeDirect);
        conversations = new MessengerConversations(session, requests, sync, roster, messages, this::setStatus);
        delivery = new MessengerDelivery(session, requests, roster, messages, this::setStatus, conversations::refreshUnknown);
        friends = new MessengerFriendRequests(session, requests, sync, roster, id -> {
            ChatUser user = currentUser.get();
            return user != null && user.matches(id);
        }, this::setStatus, avatars);
        groups = new MessengerGroups(session, requests, sync, roster, this::setStatus, this::removeGroup);
        events = new MessengerEvents(roster, delivery, conversations, friends, groups, avatars, currentUser);
        loader = new MessengerLoader(session, requests, sync, conversations, avatars, currentUser, this::setStatus);
        stream = new MessengerStream(session, this::setStatus, loader::connected, events::handle, timing);
    }

    public synchronized void start() {
        if (started || stopped) return;
        started = true;
        stream.start();
        loader.loadIfStreamBlocked(stream);
    }

    @Override public void close() {
        synchronized (this) {
            if (stopped) return;
            setStatus("Offline");
            stopped = true;
        }
        // Never hold the status monitor across publication, network cancellation or completions.
        session.close();
        userChanged.accept(null);
        loader.close();
        events.close();
        stream.close();
        conversations.close();
        teammates.clear();
        privacy.close();
        synchronized (messages) {
            delivery.close();
            messages.close();
            roster.close();
        }
        requests.close();
    }

    private String selectedConversation() {
        return conversations.selected();
    }

    private void removeDirect(String id) {
        messages.removeConversation(id);
        conversations.forget(id);
    }

    private void removeGroup(String id) {
        delivery.removeGroup(id);
        conversations.forget(id);
    }

    public String status() { return status; }
    public long statusChangedAt() { return statusChangedAt; }
    public boolean subscribed() { return !stopped && stream.isConnected(); }
    public boolean connected() { return subscribed() && loader.attempted(); }
    public boolean synchronizing() { return subscribed() && !loader.complete(); }
    public boolean ensureSession() { return session.ensure(); }
    public boolean bootstrap() { return loader.bootstrap(); }
    public MessageStore messages() { return messages; }
    public MessengerConversations conversations() { return conversations; }
    public MessengerDelivery delivery() { return delivery; }
    public MessengerFriendRequests friends() { return friends; }
    public MessengerGroups groups() { return groups; }
    public MessengerPrivacy privacy() { return privacy; }
    public MessengerTeammates teammates() { return teammates; }
    public List<Ping> activePings() { return events.activePings(); }

    public void listen(Consumer<Notice> listener) {
        events.listen(listener);
    }

    public void handleEvent(String event, String data) {
        events.handle(null, event, data);
    }

    public synchronized void setStatus(String next) {
        if (stopped) return;
        status = next;
        statusChangedAt = System.currentTimeMillis();
    }

    public void clearError() {
        if (session.active()) setStatus("Online");
    }

    public void sendPing(String serverKey, String dimension, int x, int y, int z) {
        if (roster.groups().isEmpty()) return;
        requests.post(() -> {
            if (!session.ensure()) return;
            JsonObject body = new JsonObject();
            body.addProperty("serverKey", serverKey);
            body.addProperty("dimension", dimension);
            body.addProperty("x", x);
            body.addProperty("y", y);
            body.addProperty("z", z);
            session.request("POST", "/api/chat/ping", body.toString());
        });
    }
}
