package vorga.phazeclient.implement.cosmetics;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

final class CosmeticPrewarmQueue<K, V extends AutoCloseable> {
    private final Executor executor;
    private final Map<K, CompletableFuture<V>> pending = new LinkedHashMap<>();

    CosmeticPrewarmQueue(Executor executor) {
        this.executor = executor;
    }

    synchronized void request(K key, Supplier<V> prepare) {
        if (!pending.containsKey(key)) {
            pending.put(key, CompletableFuture.supplyAsync(prepare, executor));
        }
    }

    synchronized boolean contains(K key) {
        return pending.containsKey(key);
    }

    synchronized List<V> takeReady(int budget) {
        List<V> ready = new ArrayList<>();
        Iterator<CompletableFuture<V>> iterator = pending.values().iterator();
        while (budget > ready.size() && iterator.hasNext()) {
            CompletableFuture<V> future = iterator.next();
            if (!future.isDone()) continue;
            iterator.remove();
            try {
                V value = future.getNow(null);
                if (value != null) ready.add(value);
            } catch (CompletionException ignored) {
            }
        }
        return ready;
    }

    void discard() {
        List<CompletableFuture<V>> discarded;
        synchronized (this) {
            discarded = List.copyOf(pending.values());
            pending.clear();
        }
        for (CompletableFuture<V> future : discarded) {
            future.thenAccept(value -> {
                if (value == null) return;
                try {
                    value.close();
                } catch (Exception ignored) {
                }
            });
        }
    }
}
