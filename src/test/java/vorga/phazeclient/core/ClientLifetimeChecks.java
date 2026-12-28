package vorga.phazeclient.core;

import java.util.concurrent.atomic.AtomicInteger;

/** Runs in its own headless VM, before any Fabric initialization. */
public final class ClientLifetimeChecks {
    public static void main(String[] args) {
        try {
            Main.getInstance();
            throw new AssertionError("Early lookup created an entry point");
        } catch (IllegalStateException expected) {
            if (Main.getExistingInstance() != null) throw new AssertionError("Early lookup mutated the owner");
        }
        var steps = new ShutdownSteps();
        var stopped = new AtomicInteger();
        steps.once(() -> {
            ShutdownSteps.run("test failure", () -> { throw new IllegalStateException("expected test failure"); });
            ShutdownSteps.run("test linkage", () -> { throw new NoClassDefFoundError("expected test failure"); });
            ShutdownSteps.run("remaining service", stopped::incrementAndGet);
        });
        steps.once(stopped::incrementAndGet);
        if (stopped.get() != 1) throw new AssertionError("Shutdown sequence incomplete or repeated");
        try {
            ShutdownSteps.run("fatal", () -> { throw new InternalError("fatal test"); });
            throw new AssertionError("VM error swallowed");
        } catch (InternalError expected) {
            if (!"fatal test".equals(expected.getMessage())) throw expected;
        }
        System.out.println("Early access and independent shutdown checks passed");
    }
}
