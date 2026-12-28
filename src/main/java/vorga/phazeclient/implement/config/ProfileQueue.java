package vorga.phazeclient.implement.config;

import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * One explicit profile operation at a time. Each disk step returns to the owner thread before
 * validation or the next step. The owner can finish a step directly at shutdown without waiting
 * on its own event queue. Disk tasks must never acquire the manager lock or read live modules.
 */
final class ProfileQueue {
    private final Executor writer;
    private final Executor owner;
    private final Object diskGate = new Object();
    private volatile boolean closed;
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
            if (error != null && !closed) LoggerFactory.getLogger(ProfileQueue.class).warn("Profile operation failed", error);
            result.complete(error == null ? value : failure);
        });
        return result;
    }

    <T> CompletableFuture<T> submit(Supplier<T> work) {
        return CompletableFuture.supplyAsync(() -> runDisk(work), writer);
    }

    private <T> T runDisk(Supplier<T> work) {
        synchronized (diskGate) {
            if (closed) throw new IllegalStateException("Profile queue closed");
            return work.get();
        }
    }

    /** A final write can follow a pending autosave without blocking the caller on the older write. */
    CompletableFuture<Boolean> publishAfter(CompletableFuture<Boolean> prior, Supplier<Boolean> publish) {
        if (prior == null) return submit(publish);
        return prior.handleAsync((saved, error) -> {
            if (error != null) LoggerFactory.getLogger(ProfileQueue.class).warn("Previous autosave failed", error);
            return runDisk(publish);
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
                if (closed) ready.completeExceptionally(new IllegalStateException("Profile queue closed"));
                else ready.complete(disk.join());
            } catch (CompletionException failure) {
                ready.completeExceptionally(failure.getCause());
            } finally {
                // Keep the write visible to the JVM hook during join. Completing ready may start the next step.
                if (pending == disk) pending = null;
            }
        };
        handoff = step;
        disk.whenComplete((value, error) -> {
            if (!closed) owner.execute(step);
        });
        return ready;
    }

    void stopAccepting() {
        stopping = true;
    }

    void close() {
        stopAccepting();
        synchronized (diskGate) {
            // Finish any in-flight transaction, skip queued jobs even on a borrowed executor.
            closed = true;
        }
        if (handoff != null) handoff.run();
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
