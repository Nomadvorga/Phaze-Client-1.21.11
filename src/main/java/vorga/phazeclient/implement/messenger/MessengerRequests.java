package vorga.phazeclient.implement.messenger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One IO worker owns HTTP order. A queued action is claimed either by the worker or by close(), never both. */
public final class MessengerRequests implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeMessenger");
    private final ArrayBlockingQueue<Runnable> sends = new ArrayBlockingQueue<>(32);
    private final ScheduledThreadPoolExecutor io = new ScheduledThreadPoolExecutor(1, r -> {
        Thread thread = new Thread(r, "phaze-messenger-io");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Runnable> queuedCompletions = ConcurrentHashMap.newKeySet();
    private final MessengerSession session;
    private final Consumer<String> status;

    public MessengerRequests(MessengerSession session, Consumer<String> status) {
        io.setRemoveOnCancelPolicy(true);
        this.session = session;
        this.status = status;
    }

    public ReadReceipts readReceipts(BiPredicate<String, Long> post) {
        return new ReadReceipts(io, post);
    }

    /** Fire-and-forget only. Work that unblocks the GUI must use submit. */
    public boolean post(Runnable task) {
        try {
            io.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException failure) {
                    LOG.warn("Messenger background request failed", failure);
                }
            });
            return true;
        } catch (RejectedExecutionException stopped) {
            return false;
        }
    }

    /** A follow-up queued by an event belongs to the login that observed it. */
    void postCurrent(Runnable task) {
        MessengerSession.Login source = session.generation();
        post(() -> {
            if (session.current(source)) task.run();
        });
    }

    public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
        try {
            return io.schedule(task, delay, unit);
        } catch (RejectedExecutionException stopped) {
            return null;
        }
    }

    public void submit(String error, Consumer<Boolean> completion, BooleanSupplier task) {
        submit(error, completion, false, task::getAsBoolean);
    }

    public <T> void submit(String error, Consumer<T> completion, T failed, Supplier<T> task) {
        enqueue(error, completion, failed, task, false);
    }

    public void submitSend(Consumer<Boolean> completion, BooleanSupplier task) {
        enqueue("Send failed", completion, false, task::getAsBoolean, true);
    }

    // Only the IO worker calls this, before the next page. Sends never start a second Refresh.
    void dispatchSends() {
        // Bound each batch, even if a completion immediately enqueues another send.
        for (int remaining = sends.size(); remaining > 0 && !isClosed(); remaining--) {
            Runnable send = sends.poll();
            if (send == null) break;
            send.run();
        }
    }

    boolean isClosed() {
        return io.isShutdown();
    }

    private <T> void enqueue(String error, Consumer<T> completion, T failed, Supplier<T> task, boolean priority) {
        Runnable cancel = () -> complete(completion, failed);
        queuedCompletions.add(cancel);
        Runnable action = () -> {
            // Login can block or ignore interruption. Until the action itself starts, close()
            // can still release its caller. Once claimed, only the worker knows the POST result.
            boolean claimed = false;
            T result = failed;
            try {
                if (!isClosed() && session.ensure()) {
                    claimed = queuedCompletions.remove(cancel);
                    if (claimed && !isClosed()) result = task.get();
                }
            } catch (RuntimeException malformed) {
                LOG.warn("Messenger {}", error, malformed);
                status.accept(error);
            } finally {
                if (claimed || queuedCompletions.remove(cancel)) complete(completion, result);
            }
        };
        if (priority && !sends.offer(action)) {
            if (queuedCompletions.remove(cancel)) cancel.run();
            return;
        }
        try {
            io.execute(() -> {
                // Already dispatched at a page boundary, or cancelled on shutdown.
                if (!priority || sends.remove(action)) action.run();
            });
        } catch (RejectedExecutionException stopped) {
            if (priority) sends.remove(action);
            if (queuedCompletions.remove(cancel)) cancel.run();
        }
    }

    public static <T> void complete(Consumer<T> completion, T result) {
        if (completion == null) return;
        try {
            completion.accept(result);
        } catch (RuntimeException failure) {
            LOG.warn("Messenger completion failed", failure);
        }
    }

    @Override
    public void close() {
        // shutdownNow drains delayed tasks without completing their futures.
        for (Runnable dropped : io.shutdownNow()) {
            if (dropped instanceof Future<?> future) future.cancel(false);
        }
        sends.clear();
        // shutdownNow drops queued work. Finish its UI attempts without running the HTTP calls.
        for (Runnable cancel : queuedCompletions) {
            if (queuedCompletions.remove(cancel)) cancel.run();
        }
    }
}
