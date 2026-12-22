package vorga.phazeclient.api.system.animation;

import java.util.concurrent.atomic.AtomicLong;

public final class FrameRepaint {
    private static long deadlineNanos = Long.MAX_VALUE;
    private static final AtomicLong invalidations = new AtomicLong();

    private FrameRepaint() { }

    public static void now() { deadlineNanos = Long.MIN_VALUE; }

    public static void at(long nanos) {
        if (nanos == Long.MAX_VALUE || deadlineNanos == Long.MIN_VALUE) return;
        if (nanos == Long.MIN_VALUE || deadlineNanos == Long.MAX_VALUE || nanos - deadlineNanos < 0)
            deadlineNanos = nanos;
    }

    public static void blink(long periodMs) {
        at(blinkDeadline(periodMs, System.currentTimeMillis(), System.nanoTime()));
    }

    static long blinkDeadline(long periodMs, long millis, long nanos) {
        if (periodMs <= 0 || periodMs > Long.MAX_VALUE / 1_000_000L)
            throw new IllegalArgumentException("Caret period must be positive and fit in nanoseconds");
        return nanos + (periodMs - Math.floorMod(millis, periodMs)) * 1_000_000L;
    }

    public static void invalidate() { invalidations.incrementAndGet(); }

    public static long version() { return invalidations.get(); }

    public static void reset() { deadlineNanos = Long.MAX_VALUE; }

    public static long deadline() { return deadlineNanos; }
}
