package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Serialize disk work. Next decode starts after the previous upload, so even a paused client owns
 * at most one pending set of native pixels. Only the client thread consumes successfully read data. */
final class PanoramaJobs implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(PanoramaJobs.class);
    private static final int CAPACITY = 24;
    private final ArrayDeque<Job<?, ?>> queue = new ArrayDeque<>();
    private final ArrayDeque<Job<?, ?>> priority = new ArrayDeque<>();
    private final Supplier<? extends Executor> clientExecutor;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Phaze Panorama Decoder").factory());
    private Job<?, ?> current;
    private boolean stopped;

    PanoramaJobs() {
        this(MinecraftClient::getInstance);
    }

    PanoramaJobs(Supplier<? extends Executor> clientExecutor) {
        this.clientExecutor = clientExecutor;
    }

    /** Queue pressure is retryable. A failed decode of an accepted job has different semantics. */
    record Submission<R>(boolean accepted, CompletableFuture<R> completion) {}

    /** One budget per resource and archive revision. Only a user action may retry after exhaustion. */
    static final class Retry {
        private static final int MAX_FAILURES = 3;
        private final LongSupplier nowMs;
        private int failures;
        private long retryAtMs = Long.MIN_VALUE;

        Retry() {
            this(() -> System.nanoTime() / 1_000_000L);
        }

        Retry(LongSupplier nowMs) {
            this.nowMs = nowMs;
        }

        boolean ready(boolean manual) {
            return (manual || failures < MAX_FAILURES) && nowMs.getAsLong() >= retryAtMs;
        }

        CompletableFuture<Boolean> track(Submission<Boolean> request) {
            return request.completion().thenApply(success -> {
                if (success) {
                    failures = 0;
                    retryAtMs = Long.MIN_VALUE;
                } else if (!request.accepted()) {
                    retryAtMs = nowMs.getAsLong() + 1000L;
                } else {
                    failures = Math.min(MAX_FAILURES, failures + 1);
                    retryAtMs = nowMs.getAsLong() + (1000L << (failures - 1));
                }
                return success;
            });
        }
    }

    <T> Submission<Boolean> submit(Callable<T> read, Consumer<T> install) {
        return submit(read, install, unused -> {}, false);
    }

    <T> Submission<Boolean> submit(Callable<T> read, Consumer<T> install,
                                    Consumer<T> release, boolean urgent) {
        return submit(read, value -> {
            install.accept(value);
            return true;
        }, release, urgent, false);
    }

    synchronized <T, R> Submission<R> submit(Callable<T> read, Function<T, R> install,
                                             Consumer<T> release, boolean urgent, R fallback) {
        Executor client = clientExecutor.get();
        if (stopped || client == null || queue.size() + priority.size() >= (urgent ? CAPACITY : CAPACITY - 2)) {
            return new Submission<>(false, CompletableFuture.completedFuture(fallback));
        }
        Job<T, R> job = new Job<>(client, read, install, release, fallback);
        (urgent ? priority : queue).addLast(job);
        startNext();
        return new Submission<>(true, job.done);
    }

    private void startNext() {
        if (!stopped && current == null && (!queue.isEmpty() || !priority.isEmpty())) {
            current = (priority.isEmpty() ? queue : priority).removeFirst();
            worker.execute(current::decode);
        }
    }

    @Override public void close() {
        ArrayDeque<Job<?, ?>> cancelled;
        synchronized (this) {
            if (stopped) return;
            stopped = true;
            cancelled = new ArrayDeque<>(priority);
            cancelled.addAll(queue);
            priority.clear();
            queue.clear();
            // Once publication starts, only its finally block may release the borrowed pixels.
            if (current != null && !current.publishing) {
                cancelled.addLast(current);
                current = null;
            }
        }
        worker.shutdownNow();
        cancelled.forEach(Job::cancel);
    }

    private final class Job<T, R> {
        private final Executor client;
        private final Callable<T> read;
        private final Function<T, R> install;
        private final R fallback;
        private final Consumer<T> release;
        private final CompletableFuture<R> done = new CompletableFuture<>();
        private T pending;
        private boolean publishing;

        Job(Executor client, Callable<T> read, Function<T, R> install, Consumer<T> release, R fallback) {
            this.client = client;
            this.read = read;
            this.install = install;
            this.release = release;
            this.fallback = fallback;
        }

        private void decode() {
            T value = null;
            try {
                value = read.call();
            } catch (Exception failure) {
                LOG.warn("Cannot read local panorama", failure);
            } finally {
                scheduleUpload(value);
            }
        }

        private void scheduleUpload(T value) {
            boolean cancelled;
            synchronized (PanoramaJobs.this) {
                cancelled = current != this;
                if (!cancelled) pending = value;
            }
            if (cancelled) {
                discard(value);
                return;
            }
            try {
                client.execute(() -> publish(true));
            } catch (RuntimeException failure) {
                LOG.warn("Cannot schedule panorama upload", failure);
                publish(false);
            }
        }

        private void publish(boolean upload) {
            T value;
            synchronized (PanoramaJobs.this) {
                if (current != this || publishing) return;
                publishing = true;
                value = pending;
                pending = null;
            }
            // Registry calls can submit jobs while holding the registry lock. Never call back under ours.
            R result = fallback;
            try {
                if (upload && value != null) result = install.apply(value);
            } catch (RuntimeException failure) {
                LOG.warn("Cannot upload local panorama", failure);
            } finally {
                discard(value);
                done.complete(result);
                synchronized (PanoramaJobs.this) {
                    current = null;
                    startNext();
                }
            }
        }

        private void cancel() {
            T value = pending;
            pending = null;
            discard(value);
            done.complete(fallback);
        }

        private void discard(T value) {
            if (value != null) {
                try {
                    release.accept(value);
                } catch (RuntimeException failure) {
                    LOG.warn("Cannot release panorama data", failure);
                }
            }
        }
    }
}
