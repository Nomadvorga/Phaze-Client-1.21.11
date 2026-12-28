package vorga.phazeclient.implement.menu;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/** Serialize disk work. Next decode starts after the previous upload, so even a paused client owns
 * at most one pending set of native pixels. Only the client thread consumes successfully read data. */
final class PanoramaJobs implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(PanoramaJobs.class);
    private static final int CAPACITY = 24;
    private final ArrayDeque<Job<?, ?>> queue = new ArrayDeque<>();
    private final ArrayDeque<Job<?, ?>> priority = new ArrayDeque<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Phaze Panorama Decoder").factory());
    private Job<?, ?> current;
    private boolean stopped;

    /** Queue pressure is retryable. A failed decode of an accepted job has different semantics. */
    record Submission<R>(boolean accepted, CompletableFuture<R> completion) {}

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
        MinecraftClient client = MinecraftClient.getInstance();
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

    @Override public synchronized void close() {
        stopped = true;
        worker.shutdownNow();
        for (var job : priority) job.cancel();
        priority.clear();
        for (var job : queue) job.cancel();
        queue.clear();
        if (current != null) {
            current.cancel();
            current = null;
        }
    }

    private final class Job<T, R> {
        private final MinecraftClient client;
        private final Callable<T> read;
        private final Function<T, R> install;
        private final R fallback;
        private final Consumer<T> release;
        private final CompletableFuture<R> done = new CompletableFuture<>();
        private T pending;

        Job(MinecraftClient client, Callable<T> read, Function<T, R> install, Consumer<T> release, R fallback) {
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
            synchronized (PanoramaJobs.this) {
                pending = value;
                if (stopped) {
                    discard();
                    return;
                }
                try {
                    client.execute(this::publish);
                } catch (RuntimeException failure) {
                    LOG.warn("Cannot schedule panorama upload", failure);
                    finish(fallback);
                }
            }
        }

        private void publish() {
            synchronized (PanoramaJobs.this) {
                if (stopped || current != this) return;
                R result = fallback;
                try {
                    if (pending != null) result = install.apply(pending);
                } catch (RuntimeException failure) {
                    LOG.warn("Cannot upload local panorama", failure);
                } finally {
                    finish(result);
                }
            }
        }

        private void cancel() {
            discard();
            done.complete(fallback);
        }

        private void finish(R result) {
            discard();
            current = null;
            done.complete(result);
            startNext();
        }

        private void discard() {
            T value = pending;
            pending = null;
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
