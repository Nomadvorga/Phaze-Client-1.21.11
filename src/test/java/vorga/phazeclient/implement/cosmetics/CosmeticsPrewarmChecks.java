package vorga.phazeclient.implement.cosmetics;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/** Controlled completions exercise the production handoff without a window or GPU. */
public final class CosmeticsPrewarmChecks {
    private static int checks;

    public static void main(String[] args) {
        sharedBudgetAndOwnership();
        lateDiscardAndReopen();
        failureDoesNotBlockReadyAssets();
        System.out.println("Cosmetics prewarm checks passed: " + checks);
    }

    private static void sharedBudgetAndOwnership() {
        ManualWorker worker = new ManualWorker();
        CosmeticPrewarmQueue<String, Asset> queue = new CosmeticPrewarmQueue<>(worker);
        Asset model = new Asset();
        Asset cape = new Asset();
        Asset third = new Asset();
        queue.request("model", () -> model);
        queue.request("model", () -> { throw new AssertionError("duplicate parse"); });
        queue.request("cape", () -> cape);
        queue.request("third", () -> third);
        check(worker.tasks.size() == 3, "one in-flight decode per asset");
        check(queue.takeReady(2).isEmpty(), "render thread never waits for an unfinished decode");
        worker.runAll();
        check(queue.takeReady(0).isEmpty(), "zero budget transfers no ownership");
        check(queue.takeReady(2).equals(List.of(model, cape)), "model and cape share the same two-entry budget");
        queue.discard();
        queue.discard();
        check(model.closes.get() == 0 && cape.closes.get() == 0,
                "discard cannot free assets already handed to the render thread");
        check(third.closes.get() == 1, "unused completed assets are closed exactly once");
        model.close();
        cape.close();
    }

    private static void lateDiscardAndReopen() {
        ManualWorker worker = new ManualWorker();
        CosmeticPrewarmQueue<String, Asset> queue = new CosmeticPrewarmQueue<>(worker);
        Asset stale = new Asset();
        Asset fresh = new Asset();
        queue.request("same-model", () -> stale);
        queue.discard();
        queue.request("same-model", () -> fresh);
        worker.runNext();
        check(stale.closes.get() == 1, "a completion arriving after close releases its CPU resources");
        check(queue.takeReady(2).isEmpty(), "a discarded generation never reappears after reopen");
        worker.runNext();
        check(queue.takeReady(2).equals(List.of(fresh)), "the reopened catalog receives its fresh preparation");
        queue.discard();
        check(fresh.closes.get() == 0, "late cleanup cannot close the fresh render-thread owner");
        fresh.close();
    }

    private static void failureDoesNotBlockReadyAssets() {
        ManualWorker worker = new ManualWorker();
        CosmeticPrewarmQueue<String, Asset> queue = new CosmeticPrewarmQueue<>(worker);
        Asset ready = new Asset();
        queue.request("broken", () -> { throw new IllegalStateException("fixture"); });
        queue.request("empty", () -> null);
        queue.request("ready", () -> ready);
        worker.runAll();
        check(queue.takeReady(1).equals(List.of(ready)), "failed or empty decodes do not starve a ready asset");
        check(!queue.contains("broken") && !queue.contains("empty"), "failed futures leave the queue");
        queue.discard();
        check(ready.closes.get() == 0, "the renderer owns the successful result after failure recovery");
        ready.close();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class Asset implements AutoCloseable {
        private final AtomicInteger closes = new AtomicInteger();
        @Override public void close() {
            if (closes.incrementAndGet() != 1) throw new AssertionError("asset closed twice");
        }
    }

    private static final class ManualWorker implements Executor {
        private final Queue<Runnable> tasks = new ArrayDeque<>();
        @Override public void execute(Runnable task) { tasks.add(task); }
        private void runNext() { tasks.remove().run(); }
        private void runAll() { while (!tasks.isEmpty()) runNext(); }
    }
}
