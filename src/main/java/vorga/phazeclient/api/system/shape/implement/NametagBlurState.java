package vorga.phazeclient.api.system.shape.implement;

import java.lang.ref.WeakReference;

/** Render-thread state. Never hold the local player (and through it the world) across disconnects. */
final class NametagBlurState {
    private static final long REFRESH_NS = 16_666_667L;
    private static final long SAMPLE_NS = 50_000_000L;
    private WeakReference<Object> player;
    private boolean sampled, speedPrepared, framePrepared;
    private long sampledAt, capturedAt;
    private int width, height;
    private double x, y, z;
    private float speed;

    void begin(Object currentPlayer) {
        speedPrepared = framePrepared = false;
        if (currentPlayer == null || player == null || !player.refersTo(currentPlayer)) {
            reset();
            if (currentPlayer != null) player = new WeakReference<>(currentPlayer);
        }
    }

    void reset() {
        player = null;
        sampled = speedPrepared = false;
        speed = 0;
        invalidateCapture();
    }

    void invalidateCapture() {
        width = height = -1;
        framePrepared = false;
    }

    boolean prepared(int w, int h) { return framePrepared && w == width && h == height; }

    boolean needsCapture(int w, int h, long now) {
        if (w != width || h != height) return true;
        if (!framePrepared && now - capturedAt >= REFRESH_NS) return true;
        framePrepared = true;
        return false;
    }

    /** Publish dimensions and timestamp only after the GPU copy succeeds. */
    void captured(int w, int h, long now) {
        width = w;
        height = h;
        capturedAt = now;
        framePrepared = true;
    }

    boolean speedPrepared() { return speedPrepared; }
    float speed() { return speed; }

    float sample(double px, double py, double pz, long now) {
        if (speedPrepared) return speed;
        speedPrepared = true;
        if (sampled) {
            long elapsed = now - sampledAt;
            if (elapsed < SAMPLE_NS) return speed;
            double dx = px - x, dy = py - y, dz = pz - z;
            speed = (float) (Math.sqrt(dx * dx + dy * dy + dz * dz) * 1_000_000_000.0 / elapsed);
        }
        sampled = true;
        x = px;
        y = py;
        z = pz;
        sampledAt = now;
        return speed;
    }
}
