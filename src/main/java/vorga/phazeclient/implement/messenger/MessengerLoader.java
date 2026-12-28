package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerSync.Read;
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
    private volatile Subscription latest;
    private record Refresh(Subscription source, boolean complete) {}
    private volatile Refresh refreshed;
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
        latest = null;
        refreshed = null;
        // The HTTP executor cancels its timers on close. Only its own worker touches retry.
    }

    // A partial refresh leaves the live stream usable. The UI separately reports outstanding sync.
    boolean attempted() {
        Refresh last = refreshed;
        return last != null && last.source.current();
    }

    boolean complete() {
        Refresh last = refreshed;
        return last != null && last.complete && last.source.current();
    }

    void loadIfStreamBlocked(MessengerStream stream) {
        requests.schedule(() -> {
            if (latest == null && !stream.isConnected()) refresh(null);
        }, 2L, TimeUnit.SECONDS);
    }

    void connected(Subscription source, boolean resync) {
        synchronized (this) {
            if (closed || !source.current()) return;
            latest = source;
        }
        conversations.retryPending();
        requests.post(() -> {
            // Reconnects can queue behind a long history or a POST. Skip superseded work.
            if (!source.current()) return;
            if (!refresh(source) && !resync && source.current() && !Thread.currentThread().isInterrupted()) refresh(source);
        });
    }

    private boolean refresh(Subscription source) {
        if (closed || requests.isClosed() || source != latest || source != null && !source.current()) return false;
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        boolean loaded = false;
        Read read = null;
        try {
            if (session.ensure()) {
                read = sync.read(source);
                Bootstrap result = snapshot(read);
                loaded = result == Bootstrap.COMPLETE || result == Bootstrap.FALLBACK && fallback(read);
            }
        } catch (RuntimeException failure) {
            LOG.warn("Messenger state could not be loaded", failure);
        }
        if (requests.isClosed() || Thread.currentThread().isInterrupted()) return false;
        synchronized (this) {
            // A successor queues its own refresh. Do not touch its retry delay or preload stale names.
            if (closed || source != latest || source != null && !source.current()) return false;
            if (source != null && read != null && read.current()) refreshed = new Refresh(source, loaded);
        }
        if (loaded) {
            delayMs = INITIAL_RETRY_MS;
        } else {
            retry = requests.schedule(() -> refresh(source), delayMs, TimeUnit.MILLISECONDS);
            delayMs = Math.min(300_000L, delayMs * 2L);
        }
        if (read != null && read.current()) avatars.snapshot(currentUser.get());
        return loaded;
    }

    boolean bootstrap() {
        return snapshot(sync.read(null)) == Bootstrap.COMPLETE;
    }

    private Bootstrap snapshot(Read read) {
        Bootstrap result = sync.bootstrap(read);
        if (result != Bootstrap.COMPLETE) return result;
        return read.publish(() -> {
            status.accept("Online");
            conversations.markSelected(conversations.selected());
        }) ? Bootstrap.COMPLETE : Bootstrap.RETRY;
    }

    // A malformed part must not suppress unrelated endpoints. A different login needs its own snapshot.
    private boolean fallback(Read read) {
        boolean loaded = read.current() && refreshPart("friends", () -> sync.refreshFriends(read));
        loaded &= read.current() && refreshPart("requests", () -> sync.refreshRequests(read));
        loaded &= read.current() && refreshPart("blocked users", () -> sync.refreshBlocked(read));
        loaded &= read.current() && refreshPart("conversations", () -> sync.refreshConversations(read));
        loaded &= read.current() && refreshPart("groups", () -> sync.refreshGroups(read));
        loaded &= read.current() && refreshPart("global history", () -> sync.loadMessages(GLOBAL_CONVERSATION_ID, read));
        return loaded;
    }
}
