package vorga.phazeclient.implement.messenger;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiPredicate;

/** Coalesce reads from the UI and stream. Only successful writes advance the per-chat receipt. */
public final class ReadReceipts implements AutoCloseable {
    private static final class Cursor {
        long desired;
        long confirmed;
        boolean pending;
    }

    private final Map<String, Cursor> chats = new HashMap<>();
    private final Executor io;
    private final BiPredicate<String, Long> post;
    private long reconnects;
    private boolean closed;

    @Override
    public synchronized void close() {
        closed = true;
        chats.clear();
    }

    public ReadReceipts(Executor io, BiPredicate<String, Long> post) {
        this.io = io;
        this.post = post;
    }

    public synchronized void mark(String chat, long sequence) {
        if (closed || sequence <= 0L) return;
        Cursor cursor = chats.computeIfAbsent(chat, ignored -> new Cursor());
        cursor.desired = Math.max(sequence, cursor.desired);
        enqueue(chat, cursor);
    }

    public synchronized void retryPending() {
        reconnects++;
        chats.forEach(this::enqueue);
    }

    public synchronized void forget(String chat) {
        chats.remove(chat);
    }

    private void enqueue(String chat, Cursor cursor) {
        if (cursor.pending || cursor.desired <= cursor.confirmed) return;
        cursor.pending = true;
        try {
            io.execute(() -> send(chat, cursor));
        } catch (RejectedExecutionException stopped) {
            cursor.pending = false;
        }
    }

    private void send(String chat, Cursor cursor) {
        long sequence;
        long startedAtReconnect;
        synchronized (this) {
            if (chats.get(chat) != cursor) return;
            sequence = cursor.desired;
            startedAtReconnect = reconnects;
        }
        boolean accepted = false;
        try {
            accepted = post.test(chat, sequence);
        } finally {
            synchronized (this) {
                cursor.pending = false;
                if (accepted) cursor.confirmed = sequence;
                // A reconnect during this POST could not enqueue a retry while pending was set.
                boolean retry = !accepted && reconnects != startedAtReconnect;
                if (chats.get(chat) == cursor && (cursor.desired > sequence || retry)) {
                    enqueue(chat, cursor);
                }
            }
        }
    }
}
