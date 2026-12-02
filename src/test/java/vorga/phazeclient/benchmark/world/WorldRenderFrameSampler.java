package vorga.phazeclient.benchmark.world;

import java.util.Arrays;

/** Render-thread-only, bounded collector of consecutive normal client-loop frame starts. */
public final class WorldRenderFrameSampler {
    public enum Phase { ARMED, WARMUP, SAMPLE, DIAGNOSTICS, COMPLETE }

    private final long warmupNanos, sampleNanos, diagnosticsNanos;
    private final long[] intervals;
    private Phase phase = Phase.ARMED;
    private long warmupStart, sampleStart, sampleEnd, diagnosticsEnd, previous;
    private int count;
    private boolean overflow;

    public WorldRenderFrameSampler(double warmupSeconds, double sampleSeconds, double diagnosticsSeconds, int capacity) {
        warmupNanos = nanos(warmupSeconds);
        sampleNanos = nanos(sampleSeconds);
        diagnosticsNanos = nanos(diagnosticsSeconds);
        if (capacity < 2 || capacity > 8_000_000) throw new IllegalArgumentException("frame capacity 2..8000000");
        intervals = new long[capacity];
    }

    private static long nanos(double seconds) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 3600) {
            throw new IllegalArgumentException("phase seconds must be finite and in (0,3600]");
        }
        long result = Math.round(seconds * 1_000_000_000.0);
        if (result <= 0) throw new IllegalArgumentException("phase shorter than one nanosecond");
        return result;
    }

    /** Called once at HEAD of MinecraftClient.render(boolean), never GameRenderer.render. */
    public void frameStart(long now) {
        switch (phase) {
            case ARMED -> { warmupStart = now; phase = Phase.WARMUP; }
            case WARMUP -> {
                if (now - warmupStart >= warmupNanos) {
                    sampleStart = previous = now;
                    phase = Phase.SAMPLE;
                }
            }
            case SAMPLE -> {
                long interval = now - previous;
                if (interval <= 0) throw new IllegalStateException("nonmonotonic frame clock");
                if (count < intervals.length) intervals[count++] = interval;
                else overflow = true;
                previous = now;
                if (now - sampleStart >= sampleNanos) {
                    sampleEnd = now;
                    phase = Phase.DIAGNOSTICS;
                }
            }
            case DIAGNOSTICS -> {
                if (now - sampleEnd >= diagnosticsNanos) {
                    diagnosticsEnd = now;
                    phase = Phase.COMPLETE;
                }
            }
            case COMPLETE -> { }
        }
    }

    public Phase phase() { return phase; }
    public boolean complete() { return phase == Phase.COMPLETE; }
    public boolean overflow() { return overflow; }
    public int count() { return count; }
    public double actualWarmupSeconds() { return (sampleStart - warmupStart) / 1e9; }
    public double actualSampleSeconds() { return (sampleEnd - sampleStart) / 1e9; }
    public double actualDiagnosticsSeconds() { return (diagnosticsEnd - sampleEnd) / 1e9; }

    public long[] rawNanos() {
        if (!complete()) throw new IllegalStateException("sampling has not completed");
        if (overflow) throw new IllegalStateException("raw frame capacity exceeded; result is invalid");
        return Arrays.copyOf(intervals, count);
    }

    public record Statistics(int samples, double durationSeconds, double fps, double meanMs,
                             double medianMs, double p95Ms, double p99Ms, double maxMs) { }

    /** Nearest-rank p95/p99; median is the midpoint for an even sample count. No trimming. */
    public static Statistics statistics(long[] raw) {
        if (raw.length == 0) throw new IllegalArgumentException("no full frames");
        double sum = 0;
        for (long value : raw) {
            if (value <= 0) throw new IllegalArgumentException("nonpositive frame interval");
            sum += value;
        }
        long[] sorted = raw.clone();
        Arrays.sort(sorted);
        int n = sorted.length;
        double mean = sum / n / 1e6;
        double median = n % 2 == 0 ? (sorted[n / 2 - 1] / 2.0 + sorted[n / 2] / 2.0) / 1e6
                : sorted[n / 2] / 1e6;
        return new Statistics(n, sum / 1e9, 1000.0 / mean, mean, median,
                sorted[(int) Math.ceil(n * .95) - 1] / 1e6,
                sorted[(int) Math.ceil(n * .99) - 1] / 1e6, sorted[n - 1] / 1e6);
    }
}
