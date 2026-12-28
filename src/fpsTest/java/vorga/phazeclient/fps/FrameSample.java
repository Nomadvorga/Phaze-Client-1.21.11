package vorga.phazeclient.fps;

import java.util.Arrays;

/** Only work on the render hot path is one clock read and a primitive array write. */
final class FrameSample {
    private final long[] times = new long[131072];
    private long start, last, warm, duration;
    private int frames;
    private boolean active;

    void begin(long now, long warmup, long duration) {
        this.warm = now + warmup;
        this.duration = duration;
        frames = 0;
        start = last = 0;
        active = true;
    }

    void frame(long now) {
        if (!active || now < warm) return;
        if (start == 0) {
            start = last = now;
            return;
        }
        times[frames++] = now - last;
        last = now;
        if (last - start >= duration || frames == times.length) active = false;
    }

    boolean active() { return active; }
    void stop() { active = false; }

    record Stats(int frames, double seconds, double fps, double meanMs, double medianMs, double p99Ms, double low) {
        boolean capped() { return SampleQuality.suspectedFrameCap(frames, fps, medianMs); }
    }

    Stats finish() {
        if (active || frames == 0 || last - start < duration) throw new IllegalStateException("Invalid sample window");
        Arrays.sort(times, 0, frames);
        double seconds = (last - start) / 1e9;
        int slow = Math.ceilDiv(frames, 100);
        long total = 0;
        for (int i = frames - slow; i < frames; i++) total += times[i];
        return new Stats(frames, seconds, frames / seconds, 1000 * seconds / frames,
                (times[(frames - 1) / 2] + times[frames / 2]) / 2e6,
                times[frames - frames / 100 - 1] / 1e6, slow * 1e9 / total);
    }
}
