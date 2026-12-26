package vorga.phazeclient.implement.cosmetics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/** A single pending order drives both decode and upload, with visible world assets first. */
final class CosmeticPrewarmQueue<K, V extends AutoCloseable> {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeCosmetics");
    private final Executor executor;
    private final LinkedHashMap<K, Job<V>> pending = new LinkedHashMap<>();

    private static final class Job<V> {
        final CompletableFuture<V> result = new CompletableFuture<>();
        Supplier<V> prepare;
        boolean visible;

        Job(Supplier<V> prepare) { this.prepare = prepare; }
    }

    CosmeticPrewarmQueue(Executor executor) {
        this.executor = executor;
    }

    void request(K key, Supplier<V> prepare) {
        request(key, prepare, false);
    }

    void request(K key, Supplier<V> prepare, boolean visible) {
        synchronized (this) {
            if (pending.containsKey(key)) {
                if (visible) promote(key);
                return;
            }
            Job<V> job = new Job<>(prepare);
            job.visible = visible;
            if (visible) pending.putFirst(key, job);
            else pending.put(key, job);
        }
        // Pick the next job when a worker is free, so a queued thumbnail can still be promoted.
        executor.execute(this::runNext);
    }

    private void runNext() {
        Job<V> next = null;
        Supplier<V> prepare = null;
        synchronized (this) {
            for (Job<V> job : pending.values()) {
                if (job.prepare == null) continue;
                next = job;
                prepare = job.prepare;
                job.prepare = null;
                break;
            }
        }
        if (next == null) return; // Page closed before this task started.
        try {
            next.result.complete(prepare.get());
        } catch (Throwable failure) {
            next.result.completeExceptionally(failure);
        }
    }

    synchronized boolean promote(K key) {
        Job<V> job = pending.get(key);
        if (job == null) return false;
        if (!job.visible) {
            job.visible = true;
            pending.putFirst(key, job);
        }
        return true;
    }

    synchronized boolean contains(K key) {
        return pending.containsKey(key);
    }

    synchronized List<V> takeReady(int budget) {
        if (budget <= 0 || pending.isEmpty()) return List.of();
        List<V> ready = new ArrayList<>();
        var iterator = pending.entrySet().iterator();
        while (budget > ready.size() && iterator.hasNext()) {
            var entry = iterator.next();
            CompletableFuture<V> future = entry.getValue().result;
            if (!future.isDone()) continue;
            iterator.remove();
            try {
                V value = future.getNow(null);
                if (value != null) ready.add(value);
            } catch (CompletionException failure) {
                LOG.warn("Cosmetic preparation failed for {}", entry.getKey(), failure.getCause());
            }
        }
        return ready;
    }

    void discard() { discard(false); }

    void discard(boolean keepVisible) {
        List<CompletableFuture<V>> discarded = new ArrayList<>();
        synchronized (this) {
            var iterator = pending.values().iterator();
            while (iterator.hasNext()) {
                Job<V> job = iterator.next();
                if (keepVisible && job.visible) continue;
                iterator.remove();
                if (job.prepare == null) discarded.add(job.result);
            }
        }
        for (CompletableFuture<V> future : discarded) {
            future.thenAccept(value -> {
                if (value == null) return;
                try {
                    value.close();
                } catch (Exception failure) {
                    LOG.warn("Could not close discarded cosmetic", failure);
                }
            });
        }
    }
}
