package vorga.phazeclient.api.system.shape.implement;

/** Only resolved Kawase pixels may live for one extra capture. Geometry, tint and content stay live. */
final class HudBlurCadence {
    private static final float FRESH = Float.POSITIVE_INFINITY;
    private static final float MEDIUM = 16f;
    private static final float SATURATED = 24f;
    // Slider 24 before the kernel clamps: 24 * (0.14 + 0.20 * 24/32) * 2.5 * 2.5.
    private static final float STRONG = 43.5f;
    private boolean mediumAtCap;
    private int phase;
    private long last;
    private float yaw, pitch;
    private double x, y, z;

    void observe(float requested) {
        // Sliders 16..32 share a kernel. Let the faster consumer win when both share a texture.
        if (requested >= SATURATED && requested < STRONG) mediumAtCap = true;
    }

    void reset() {
        phase = 0;
        mediumAtCap = false;
        last = 0;
    }

    float begin(long now, float yaw, float pitch, double x, double y, double z) {
        double dx = x - this.x, dy = y - this.y, dz = z - this.z;
        long elapsed = now - last;
        boolean steady = last != 0 && elapsed > 0 && elapsed <= 11_000_000L
                && Math.abs(yaw - this.yaw) + Math.abs(pitch - this.pitch) < 1f
                && dx * dx + dy * dy + dz * dz < 0.01;
        last = now;
        this.yaw = yaw; this.pitch = pitch;
        this.x = x; this.y = y; this.z = z;
        boolean shared = mediumAtCap;
        mediumAtCap = false;
        phase = steady ? (phase + 1) % 6 : 1;
        // At 120 captures/s, keep one of six medium results and every other strong result.
        // Odd phases always refresh, including the first frame after motion or a stall.
        if (phase == 0) return MEDIUM;
        return !shared && (phase & 1) == 0 ? SATURATED : FRESH;
    }
}
