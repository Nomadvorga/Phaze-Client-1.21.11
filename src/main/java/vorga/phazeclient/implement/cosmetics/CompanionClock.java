package vorga.phazeclient.implement.cosmetics;

/** Keeps pet interpolation bounded without stretching trail lifetimes on a slow frame. */
final class CompanionClock {
    private boolean running;
    private long previous;
    private double seconds;

    void reset() {
        running = false;
        seconds = 0;
    }

    double advance(long now, boolean paused) {
        double elapsed = running && !paused ? Math.max(0L, now - previous) * 1e-9 : 0;
        previous = now;
        running = !paused;
        seconds += elapsed;
        return Math.min(0.1, elapsed);
    }

    double seconds() { return seconds; }
}
