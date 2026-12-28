package vorga.phazeclient.core;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.Consumer;

/** Both Fabric entry points share one client-thread lifetime. Callbacks may outlive their owner. */
final class ClientLifetime {
    private enum Phase { NEW, STARTING, READY, STARTING_CLIENT, RUNNING, STOPPING, CLOSED }

    private final Deque<Runnable> cleanup = new ArrayDeque<>();
    private final Deque<Runnable> afterBarrier = new ArrayDeque<>();
    private volatile Phase phase = Phase.NEW;
    private final Consumer<Runnable> normalShutdown;
    private boolean stopRequested;

    ClientLifetime(Consumer<Runnable> normalShutdown) {
        this.normalShutdown = Objects.requireNonNull(normalShutdown);
    }

    boolean active() {
        Phase current = phase;
        return current == Phase.READY || current == Phase.RUNNING;
    }

    synchronized void start(Runnable setup) {
        if (phase != Phase.NEW) throw new IllegalStateException("Core startup already attempted");
        initialize(Phase.STARTING, Phase.READY, setup);
    }

    synchronized void startClient(Runnable setup) {
        if (phase == Phase.RUNNING) return;
        if (phase != Phase.READY) throw new IllegalStateException("Client requires a running core");
        initialize(Phase.STARTING_CLIENT, Phase.RUNNING, setup);
    }

    private void initialize(Phase starting, Phase ready, Runnable setup) {
        phase = starting;
        try {
            setup.run();
            if (stopRequested) throw new IllegalStateException("Stopped during startup");
            phase = ready;
        } catch (RuntimeException | Error failure) {
            // A partially applied profile must never replace the user's last saved profile.
            finish(false);
            throw failure;
        }
    }

    /** Register before starting a service, so even a failing start has a matching stop. */
    synchronized void onClose(String name, Runnable stop) {
        register(cleanup, name, stop);
    }

    synchronized void afterProfiles(String name, Runnable stop) {
        register(afterBarrier, name, stop);
    }

    private void register(Deque<Runnable> steps, String name, Runnable stop) {
        if (phase != Phase.STARTING && phase != Phase.STARTING_CLIENT) {
            throw new IllegalStateException("Cleanup registered outside startup");
        }
        Objects.requireNonNull(stop);
        steps.push(() -> ShutdownSteps.run(name, stop));
    }

    synchronized void stop() {
        if (active()) finish(true);
        else if (phase == Phase.STARTING || phase == Phase.STARTING_CLIENT) stopRequested = true;
    }

    private void finish(boolean save) {
        phase = Phase.STOPPING;
        try {
            if (save) normalShutdown.accept(this::stopServices);
            else stopServices();
        } finally {
            while (!afterBarrier.isEmpty()) afterBarrier.pop().run();
            phase = Phase.CLOSED;
        }
    }

    private void stopServices() {
        while (!cleanup.isEmpty()) cleanup.pop().run();
    }
}
