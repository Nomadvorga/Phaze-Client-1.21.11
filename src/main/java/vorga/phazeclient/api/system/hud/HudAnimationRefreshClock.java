package vorga.phazeclient.api.system.hud;

public final class HudAnimationRefreshClock {
    /** One deadline for dynamic content, its backdrop and the editor's isolated panel. */
    public static final int HZ = 120;
    private static final long INTERVAL = 1_000_000_000L / HZ;
    private long next;
    private boolean initialized;

    public boolean due(long now) { return !initialized || now - next >= 0; }

    public void captured(long started) {
        if (!initialized || started - next < 0) next = started + INTERVAL;
        else next = started + INTERVAL - (started - next) % INTERVAL;
        initialized = true;
    }

    public void reset() { initialized = false; }
}
