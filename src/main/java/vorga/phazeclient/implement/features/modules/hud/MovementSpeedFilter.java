package vorga.phazeclient.implement.features.modules.hud;

/** One movement measurement per game tick, sampled at the HUD's presentation time. */
final class MovementSpeedFilter {
    private static final int TICKS_PER_SECOND = 20;
    private static final long STALE_NANOS = 2_000_000_000L;
    private static final double UNCONFIRMED_STEP_SQUARED = 8.0 * 8.0;

    private boolean initialized, pending, groundOnly;
    private int tick, averageHz;
    private long lastFrame, nextSample;
    private double lastX, lastY, lastZ, lastPhase;
    private double stepX, stepY, stepZ;
    private double speed, from, target;

    void reset() {
        initialized = false;
    }

    double sample(long nowNanos, int age, float tickProgress, boolean horizontal, int samplesPerSecond,
                  double previousX, double previousY, double previousZ, double x, double y, double z) {
        int rate = Math.clamp(samplesPerSecond, 0, 50);
        long ticks = (long) age - tick;
        boolean linked = initialized && ticks >= 0 && ticks <= TICKS_PER_SECOND * 2
                && nowNanos >= lastFrame && nowNanos - lastFrame <= STALE_NANOS;
        lastFrame = nowNanos;

        double dx = x - previousX, dy = y - previousY, dz = z - previousZ;
        boolean repeated = linked && ticks == 0 && x == lastX && y == lastY && z == lastZ
                && dx == stepX && dy == stepY && dz == stepZ;
        if (repeated && pending) return 0;
        boolean restart = !linked || pending || horizontal != groundOnly || rate != averageHz;
        long previousEnd = ((long) tick + 1) * rate;
        double skipped = speed;
        double measured = speed;
        if (!repeated || restart) {
            double total = squared(dx, dy, dz);
            if (!Double.isFinite(total)) {
                reset();
                return 0;
            }
            // A long step alone is ambiguous. Only a separate, contiguous step can confirm it.
            boolean confirmed = repeated || total <= UNCONFIRMED_STEP_SQUARED;
            if (linked && ticks == 1 && previousX == lastX && previousY == lastY && previousZ == lastZ) {
                confirmed = confirmed || consistent(dx, dy, dz, stepX, stepY, stepZ);
            } else if (linked && ticks > 1) {
                // The endpoints bound the skipped ticks. Estimate their mean displacement and
                // reject a jump unrelated to either measured step rather than averaging it in.
                double gx = (previousX - lastX) / (ticks - 1);
                double gy = (previousY - lastY) / (ticks - 1);
                double gz = (previousZ - lastZ) / (ticks - 1);
                double gap = squared(gx, gy, gz);
                boolean matchesCurrent = consistent(gx, gy, gz, dx, dy, dz);
                confirmed = confirmed || matchesCurrent;
                if (!Double.isFinite(gap) || gap > Math.max(total, squared(stepX, stepY, stepZ))
                        && !matchesCurrent && !consistent(gx, gy, gz, stepX, stepY, stepZ)) {
                    restart = true;
                } else {
                    skipped = velocity(horizontal, gx, gy, gz);
                }
            } else {
                // A correction can replace either endpoint, including within the same tick.
                restart = true;
            }
            initialized = true;
            tick = age;
            lastX = x;
            lastY = y;
            lastZ = z;
            stepX = dx;
            stepY = dy;
            stepZ = dz;
            pending = !confirmed;
            if (pending) return 0;
            measured = velocity(horizontal, dx, dy, dz);
        }

        double phase = Math.clamp(tickProgress, 0.0F, 1.0F);
        if (!restart && ticks == 0) phase = Math.max(lastPhase, phase);
        lastPhase = phase;
        // In ticks multiplied by Hz, every averaging interval is exactly 20 units. This keeps
        // non-divisor rates (e.g. 7 Hz) on the same sample boundaries at any frame cadence.
        long start = (long) age * rate;
        if (restart) {
            groundOnly = horizontal;
            averageHz = rate;
            nextSample = start + TICKS_PER_SECOND;
            from = target = measured;
        } else if (rate == 0) {
            if (ticks != 0) {
                from = skipped;
                target = measured;
            }
        } else {
            double time = start + phase * rate;
            // Finish the last observed tick before filling skipped intervals. A boundary at the end
            // of this tick belongs to the next tick, even when the frozen client reports 1.0.
            while (nextSample <= time && nextSample < start + rate) {
                from = target;
                double sample = nextSample >= start ? measured : nextSample < previousEnd ? speed : skipped;
                target = (from + sample) * 0.5;
                nextSample += TICKS_PER_SECOND;
            }
            phase = (time - (nextSample - TICKS_PER_SECOND)) / TICKS_PER_SECOND;
        }
        speed = measured;
        return from + (target - from) * phase;
    }

    private static double velocity(boolean horizontal, double x, double y, double z) {
        double value = Math.sqrt(squared(x, horizontal ? 0 : y, z)) * TICKS_PER_SECOND;
        return value < 0.01 ? 0 : value;
    }

    private static boolean consistent(double x, double y, double z, double a, double b, double c) {
        // Limit vector changes relative to the shorter step, so a jump and its return never agree.
        return squared(x - a, y - b, z - c) <= Math.min(squared(x, y, z), squared(a, b, c));
    }

    private static double squared(double x, double y, double z) {
        return x * x + y * y + z * z;
    }
}
