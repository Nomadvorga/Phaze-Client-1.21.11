package vorga.phazeclient.core;

import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.api.feature.module.setting.Setting;
import vorga.phazeclient.base.util.WorkerShutdown;
import vorga.phazeclient.core.client.HudSettingsObserver;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Runs in its own headless VM, before any Fabric initialization. */
public final class ClientLifetimeChecks {
    public static void main(String[] args) throws Exception {
        try {
            Main.getInstance();
            throw new AssertionError("Early lookup created an entry point");
        } catch (IllegalStateException expected) {
            if (Main.getExistingInstance() != null) throw new AssertionError("Early lookup mutated the owner");
        }
        cleanupRegistration();
        startupFailures();
        normalShutdown();
        interruptedStartup();
        settingsSubscription();
        rollbackStopsWorker();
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
        System.out.println("Entry point, rollback, worker cancellation, reload and shutdown checks passed");
    }

    private static void startupFailures() {
        for (int step = 0; step < 4; step++) {
            int failAt = step;
            var order = new StringBuilder();
            var failure = new NoClassDefFoundError("injected startup failure");
            var lifetime = new ClientLifetime(cleanup -> order.append('!'));
            try {
                lifetime.start(() -> {
                    lifetime.afterProfiles("profile close", () -> order.append('p'));
                    if (failAt == 0) throw failure;
                    lifetime.onClose("first", () -> order.append('a'));
                    if (failAt == 1) throw failure;
                    lifetime.onClose("partly started", () -> {
                        order.append('b');
                        throw new IllegalStateException("expected rollback failure");
                    });
                    if (failAt == 2) throw failure;
                });
                lifetime.startClient(() -> {
                    lifetime.onClose("client", () -> order.append('c'));
                    throw failure;
                });
                throw new AssertionError("Startup failure swallowed");
            } catch (NoClassDefFoundError expected) {
                if (failure != expected) throw expected;
            }
            lifetime.stop();
            String expected = new String[]{"p", "ap", "bap", "cbap"}[step];
            if (lifetime.active() || !order.toString().equals(expected)) {
                throw new AssertionError("Rollback " + step + " saved a profile or leaked a resource: " + order);
            }
            try {
                lifetime.startClient(() -> order.append('!'));
                throw new AssertionError("Client restarted after rollback");
            } catch (IllegalStateException expectedFailure) {
                if (!order.toString().equals(expected)) throw new AssertionError("Late startup");
            }
        }
    }

    private static void normalShutdown() {
        for (boolean initializeClient : new boolean[]{false, true}) {
            var order = new StringBuilder();
            var shutdown = new ShutdownSteps();
            var lifetime = new ClientLifetime(cleanup -> shutdown.stop(
                    () -> order.append('s'), cleanup, () -> order.append('w')));
            lifetime.start(() -> {
                lifetime.afterProfiles("profile close", () -> order.append('p'));
                lifetime.onClose("core", () -> {
                    if (lifetime.active()) order.append('!');
                    lifetime.stop();
                    order.append('a');
                });
            });
            if (!lifetime.active()) throw new AssertionError("Core inactive");
            if (initializeClient) {
                lifetime.startClient(() -> lifetime.onClose("client", () -> {
                    order.append('b');
                    throw new IllegalStateException("expected disposal failure");
                }));
                lifetime.startClient(() -> order.append('!'));
            }
            lifetime.stop();
            lifetime.stop();
            if (lifetime.active() || !order.toString().equals(initializeClient ? "sbawp" : "sawp")) {
                throw new AssertionError("Incorrect shutdown order " + order);
            }
        }
    }

    private static void settingsSubscription() {
        class Change extends Setting {
            Change(String module) { super("check"); setModuleContext(module); }
            void fire() { notifyChange(); }
        }
        ModuleProvider modules = new ModuleProvider();
        var panel = ComboCounterHud.getInstance();
        modules.register(panel);
        var hud = new Change(panel.getIdentifier());
        var unrelated = new Change("unrelated");
        var invalidations = new AtomicInteger();
        var writes = new AtomicInteger();
        var observer = new HudSettingsObserver(modules, invalidations::incrementAndGet);
        var lifetime = new ClientLifetime(Runnable::run);
        var events = new ClientEvents(lifetime, modules, writes::incrementAndGet, () -> {}, observer::changed,
                null, null, null);
        var independent = new AtomicInteger();
        try (var other = Setting.subscribeGlobal(setting -> independent.incrementAndGet())) {
            lifetime.start(() -> {
                hud.fire(); // Profile load before subscription.
                ClientServices.subscribeSettings(lifetime, events);
                hud.fire(); // Setup is still in progress.
            });
            unrelated.fire();
            hud.fire();
            lifetime.stop();
            hud.fire();
            events.settingChanged(hud); // A retained callback must also be inert.
            if (writes.get() != 2 || invalidations.get() != 1 || independent.get() != 5) {
                throw new AssertionError("Settings subscription duplicated, fired during load or outlived its owner");
            }
        }
    }

    private static void interruptedStartup() {
        var closed = new AtomicInteger();
        var lifetime = new ClientLifetime(cleanup -> { throw new AssertionError("Saved incomplete startup"); });
        try {
            lifetime.start(() -> {
                lifetime.onClose("owned", closed::incrementAndGet);
                lifetime.stop();
            });
            throw new AssertionError("Interrupted startup succeeded");
        } catch (IllegalStateException expected) {
            if (lifetime.active() || closed.get() != 1) throw new AssertionError("Interrupted startup leaked");
        }
    }

    private static void rollbackStopsWorker() throws Exception {
        var lifetime = new ClientLifetime(Runnable::run);
        var worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("phaze-rollback-test").factory());
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var thread = new AtomicReference<Thread>();
        var results = new AtomicInteger();
        var failure = new IllegalStateException("client startup");
        lifetime.start(() -> lifetime.onClose("worker", () -> WorkerShutdown.stop(worker)));
        worker.execute(() -> {
            thread.set(Thread.currentThread());
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                interrupted.countDown();
            }
            if (lifetime.active()) results.incrementAndGet();
        });
        var queued = worker.submit(results::incrementAndGet);
        try {
            if (!started.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker never started");
            lifetime.startClient(() -> { throw failure; });
            throw new AssertionError("Client failure swallowed");
        } catch (IllegalStateException expected) {
            if (failure != expected) throw expected;
        } finally {
            lifetime.stop();
        }
        thread.get().join(1000);
        if (!worker.isTerminated() || thread.get().isAlive() || !queued.isCancelled()
                || interrupted.getCount() != 0 || results.get() != 0) throw new AssertionError("Worker survived rollback");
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
