package vorga.phazeclient.implement.hud;

import vorga.phazeclient.api.system.hud.HudAnimationRefreshClock;

/** Keep sub-byte progress between captures, including the isolated panel during editing. */
final class HudColorTransition {
    private boolean initialized, active;
    private long sampledAt;
    private float a, r, g, b;
    private int color;

    boolean active() { return active; }

    int sample(int target, long nowNs) {
        long elapsed = nowNs - sampledAt;
        sampledAt = nowNs;
        if (initialized && !active && target == color) return color;
        if (initialized) {
            // A static label may have slept for minutes before a user picks a new color.
            if (!active && elapsed > 100_000_000L) elapsed = 1_000_000_000L / HudAnimationRefreshClock.HZ;
            float step = (float) -Math.expm1(-12.0e-9 * Math.max(0L, elapsed));
            a += ((target >>> 24) - a) * step;
            r += ((target >>> 16 & 255) - r) * step;
            g += ((target >>> 8 & 255) - g) * step;
            b += ((target & 255) - b) * step;
            color = Math.round(a) << 24 | Math.round(r) << 16 | Math.round(g) << 8 | Math.round(b);
            active = color != target;
            if (active) return color;
        }
        initialized = true;
        a = target >>> 24;
        r = target >>> 16 & 255;
        g = target >>> 8 & 255;
        b = target & 255;
        return color = target;
    }
}
