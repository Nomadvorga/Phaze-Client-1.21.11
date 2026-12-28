package vorga.phazeclient.core;

import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/** A single failing Fabric listener would otherwise prevent all subsequent listeners from running. */
public final class ShutdownSteps {
    private final AtomicBoolean started = new AtomicBoolean();

    public void once(Runnable sequence) {
        if (started.compareAndSet(false, true)) sequence.run();
    }

    public static void run(String name, Runnable step) {
        try {
            step.run();
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (RuntimeException | Error failure) {
            LoggerFactory.getLogger("PhazeShutdown").warn("Failed to stop {}", name, failure);
        }
    }
}
