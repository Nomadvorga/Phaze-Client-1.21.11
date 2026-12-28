package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One explicit profile operation at a time. Each disk step returns to the owner thread before
 * validation or the next step. The owner can finish a step directly at shutdown without waiting
 * on its own event queue. Disk tasks must never acquire the manager lock or read live modules.
 */
final class ProfileQueue {
    private final Executor writer;
    private final Executor owner;
    private volatile CompletableFuture<?> pending;
    private Runnable handoff;
    private boolean busy;
    private boolean background;
    private boolean stopping;

    ProfileQueue(Executor writer, Executor owner) {
        this.writer = writer;
        this.owner = owner;
    }

    boolean busy() {
        return busy || stopping;
    }

    <T> CompletableFuture<T> start(boolean background, T failure, Supplier<CompletableFuture<T>> action) {
        if (busy()) return CompletableFuture.completedFuture(failure);
        this.background = background;
        busy = true;
        // An independent result prevents a cancelled UI callback from skipping transaction cleanup.
        CompletableFuture<T> result = new CompletableFuture<>();
        CompletableFuture.completedFuture(null).thenCompose(ignored -> action.get()).whenComplete((value, error) -> {
            busy = false;
            if (error != null) LoggerFactory.getLogger(ProfileQueue.class).warn("Profile operation failed", error);
            result.complete(error == null ? value : failure);
        });
        return result;
    }

    <T> CompletableFuture<T> submit(Supplier<T> work) {
        return CompletableFuture.supplyAsync(work, writer);
    }

    /** A final write can follow a pending autosave without blocking the caller on the older write. */
    CompletableFuture<Boolean> publishAfter(CompletableFuture<Boolean> prior, Function<Boolean, Boolean> publish) {
        if (prior == null) return submit(() -> publish.apply(false));
        return prior.handleAsync((saved, error) -> {
            if (error != null) LoggerFactory.getLogger(ProfileQueue.class).warn("Previous autosave failed", error);
            return publish.apply(Boolean.TRUE.equals(saved));
        }, writer);
    }

    <T> CompletableFuture<T> io(Supplier<T> work) {
        if (!background) return CompletableFuture.completedFuture(work.get());
        return await(submit(work));
    }

    <T> CompletableFuture<T> await(CompletableFuture<T> disk) {
        if (!background || disk.isDone()) return disk;
        if (handoff != null) throw new IllegalStateException("Overlapping config I/O steps");
        CompletableFuture<T> ready = new CompletableFuture<>();
        pending = disk;
        Runnable step = () -> {
            if (pending != disk || handoff == null) return; // Already claimed by normal shutdown.
            handoff = null;
            try {
                ready.complete(disk.join());
            } catch (CompletionException failure) {
                ready.completeExceptionally(failure.getCause());
            } finally {
                // Keep the write visible to the JVM hook during join. Completing ready may start the next step.
                if (pending == disk) pending = null;
            }
        };
        handoff = step;
        disk.whenComplete((value, error) -> owner.execute(step));
        return ready;
    }

    void stopAccepting() {
        stopping = true;
    }

    void drain() {
        stopAccepting();
        while (handoff != null) handoff.run();
    }

    // Last-resort JVM hook. Never wait on a client callback or touch any mutable game state.
    void finishPendingOnExit(CompletableFuture<?> autoSave) {
        CompletableFuture<?> disk = pending;
        try {
            CompletableFuture.allOf(disk == null ? CompletableFuture.completedFuture(null) : disk,
                    autoSave == null ? CompletableFuture.completedFuture(null) : autoSave).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ex) {
            LoggerFactory.getLogger(ProfileQueue.class).warn("Could not finish pending profile write on exit", ex);
        }
    }
}
