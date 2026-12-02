package vorga.phazeclient.api.system.animation;

import java.util.concurrent.atomic.AtomicLong;

/** Deadlines reported while recording cached GUI content; invalidations also work between frames. */
public final class FrameRepaint {
    private static long deadlineNanos = Long.MAX_VALUE;
    private static final AtomicLong invalidations = new AtomicLong();

    private FrameRepaint() { }

    /** A rendered animation needs another frame. Called on the render thread. */
    public static void now() { deadlineNanos = Long.MIN_VALUE; }

    public static void at(long nanos) {
        if (nanos == Long.MAX_VALUE || deadlineNanos == Long.MIN_VALUE) return;
        if (nanos == Long.MIN_VALUE || deadlineNanos == Long.MAX_VALUE || nanos - deadlineNanos < 0)
            deadlineNanos = nanos;
    }

    /** For a caret toggled by {@code currentTimeMillis() / periodMs}. */
    public static void blink(long periodMs) {
        at(blinkDeadline(periodMs, System.currentTimeMillis(), System.nanoTime()));
    }

    static long blinkDeadline(long periodMs, long millis, long nanos) {
        if (periodMs <= 0 || periodMs > Long.MAX_VALUE / 1_000_000L)
            throw new IllegalArgumentException("Caret period must be positive and fit in nanoseconds");
        return nanos + (periodMs - Math.floorMod(millis, periodMs)) * 1_000_000L;
    }

    /** Thread-safe notification after publishing new messenger/config/resource data, including during a capture. */
    public static void invalidate() { invalidations.incrementAndGet(); }

    public static long version() { return invalidations.get(); }

    /** Starts/ends render-thread deadline collection; never acknowledges or discards invalidations. */
    public static void reset() { deadlineNanos = Long.MAX_VALUE; }

    public static long deadline() { return deadlineNanos; }
}
