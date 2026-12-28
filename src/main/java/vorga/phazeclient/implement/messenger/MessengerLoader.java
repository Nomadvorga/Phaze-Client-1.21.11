package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSession.Login;
import vorga.phazeclient.implement.messenger.MessengerStream.Subscription;
import vorga.phazeclient.implement.messenger.MessengerSync.Bootstrap;
import vorga.phazeclient.implement.messenger.model.ChatUser;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static vorga.phazeclient.implement.messenger.MessengerSync.refreshPart;
import static vorga.phazeclient.implement.messenger.model.Conversation.GLOBAL_CONVERSATION_ID;

/** One HTTP worker owns the initial snapshot, compatibility reads and the single retry timer. */
final class MessengerLoader implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private static final long INITIAL_RETRY_MS = 5_000L;
    private final MessengerSession session;
    private final MessengerRequests requests;
    private final MessengerSync sync;
    private final MessengerConversations conversations;
    private final MessengerAvatars avatars;
    private final Supplier<ChatUser> currentUser;
    private final Consumer<String> status;
    private volatile Login refreshed;
    private volatile boolean closed;
    private ScheduledFuture<?> retry;
    private long delayMs = INITIAL_RETRY_MS;

    MessengerLoader(MessengerSession session, MessengerRequests requests, MessengerSync sync,
                    MessengerConversations conversations, MessengerAvatars avatars,
                    Supplier<ChatUser> currentUser, Consumer<String> status) {
        this.session = session;
        this.requests = requests;
        this.sync = sync;
        this.conversations = conversations;
        this.avatars = avatars;
        this.currentUser = currentUser;
        this.status = status;
    }

    @Override public synchronized void close() {
        closed = true;
        refreshed = null;
        // The HTTP executor cancels its timers on close. Only its own worker touches retry.
    }

    boolean ready() {
        return session.current(refreshed);
    }

    void loadIfStreamBlocked(MessengerStream stream) {
        requests.schedule(() -> {
            if (!stream.isConnected() && !ready()) refresh();
        }, 2L, TimeUnit.SECONDS);
    }

    void connected(Subscription source, boolean resync) {
        if (!source.current()) return;
        conversations.retryPending();
        requests.post(() -> {
            // Reconnects can queue behind a long history or a POST. Skip superseded work.
            if (!source.current()) return;
            if (!refresh() && !resync && source.current() && !Thread.currentThread().isInterrupted()) refresh();
        });
    }

    private boolean refresh() {
        if (closed || requests.isClosed()) return false;
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        boolean loaded = false;
        Login login = null;
        try {
            if (session.ensure()) {
                login = session.generation();
                Bootstrap result = snapshot(login);
                loaded = result == Bootstrap.COMPLETE || result == Bootstrap.FALLBACK && fallback(login);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Messenger state could not be loaded", failure);
        }
        if (requests.isClosed() || Thread.currentThread().isInterrupted()) return false;
        synchronized (this) {
            if (closed) return false;
            refreshed = login;
        }
        if (loaded) {
            delayMs = INITIAL_RETRY_MS;
        } else {
            retry = requests.schedule(this::refresh, delayMs, TimeUnit.MILLISECONDS);
            delayMs = Math.min(300_000L, delayMs * 2L);
        }
        if (session.current(login)) avatars.snapshot(currentUser.get());
        return loaded;
    }

    boolean bootstrap() {
        return snapshot(session.generation()) == Bootstrap.COMPLETE;
    }

    private Bootstrap snapshot(Login login) {
        Bootstrap result = sync.bootstrap(login);
        if (result != Bootstrap.COMPLETE) return result;
        return session.publish(login, () -> {
            status.accept("Online");
            conversations.markSelected(conversations.selected());
        }) ? Bootstrap.COMPLETE : Bootstrap.RETRY;
    }

    // A malformed part must not suppress unrelated endpoints. A different login needs its own snapshot.
    private boolean fallback(Login login) {
        boolean loaded = session.current(login) && refreshPart("friends", sync::refreshFriends);
        loaded &= session.current(login) && refreshPart("requests", sync::refreshRequests);
        loaded &= session.current(login) && refreshPart("blocked users", sync::refreshBlocked);
        loaded &= session.current(login) && refreshPart("conversations", sync::refreshConversations);
        loaded &= session.current(login) && refreshPart("groups", sync::refreshGroups);
        loaded &= session.current(login) && refreshPart("global history", () -> sync.loadMessages(GLOBAL_CONVERSATION_ID));
        return loaded;
    }
}
