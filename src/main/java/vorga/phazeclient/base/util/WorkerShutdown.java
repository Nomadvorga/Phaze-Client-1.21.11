package vorga.phazeclient.base.util;

import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Interrupt work first. Wait only on final disposal and never under a service lock. */
public final class WorkerShutdown {
    private WorkerShutdown() {}

    public static void cancel(ExecutorService worker) {
        for (Runnable queued : worker.shutdownNow()) {
            if (queued instanceof Future<?> task) task.cancel(false);
        }
    }

    public static void await(ExecutorService worker) {
        try {
            if (!worker.awaitTermination(250, TimeUnit.MILLISECONDS)) {
                LoggerFactory.getLogger("PhazeShutdown").warn("Worker still finishing after cancellation: {}", worker);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public static void stop(ExecutorService worker) {
        cancel(worker);
        await(worker);
    }
}
