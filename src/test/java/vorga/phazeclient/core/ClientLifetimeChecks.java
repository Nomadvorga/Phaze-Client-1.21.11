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
        cleanupRegistration();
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
        independentReloads();
        System.out.println("Early access, independent resource reload and shutdown checks passed");
    }

    private static void cleanupRegistration() {
        Main owner = new Main();
        try {
            owner.registerClientCleanup(null);
            throw new AssertionError("Null cleanup accepted");
        } catch (NullPointerException expected) {
            owner.registerClientCleanup(() -> {});
        }
        try {
            owner.registerClientCleanup(() -> {});
            throw new AssertionError("Cleanup replaced");
        } catch (IllegalStateException expected) {
            if (Main.getExistingInstance() != null) throw new AssertionError("Uninitialized owner published");
        }
    }

    private static void independentReloads() {
        var order = new StringBuilder();
        var first = new IllegalStateException("shader");
        var later = new NoClassDefFoundError("font");
        try {
            ReloadSteps.run(
                    () -> { order.append('a'); throw first; },
                    () -> order.append('b'),
                    () -> { order.append('c'); throw first; },
                    () -> { order.append('d'); throw later; },
                    () -> order.append('e'));
            throw new AssertionError("Failed reload reported success");
        } catch (IllegalStateException expected) {
            if (expected != first || expected.getSuppressed().length != 1 || expected.getSuppressed()[0] != later
                    || !order.toString().equals("abcde")) throw new AssertionError("Incomplete cleanup or lost cause", expected);
        }
        try {
            ReloadSteps.run(() -> { throw later; }, () -> order.append('f'));
            throw new AssertionError("Linkage error swallowed");
        } catch (NoClassDefFoundError expected) {
            if (expected != later) throw expected;
        }
        var fatal = new InternalError("fatal test");
        try {
            ReloadSteps.run(() -> { throw first; }, () -> { throw fatal; }, () -> order.append('!'));
            throw new AssertionError("Fatal reload failure swallowed");
        } catch (InternalError expected) {
            if (expected != fatal) throw expected;
        }
        ReloadSteps.run(() -> order.append('g'));
        if (!order.toString().equals("abcdefg")) throw new AssertionError("Incorrect reload order: " + order);
    }
}
