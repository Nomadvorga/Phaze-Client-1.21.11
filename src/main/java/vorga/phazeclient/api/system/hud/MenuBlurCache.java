package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Render-thread metadata. Each entry owns a stable index in the renderer's lazy target array. */
public final class MenuBlurCache<R> {
    public static final int CAPACITY = 4;
    private static final long CAPTURE_INTERVAL_NS = 16_666_667L;
    private static final float RADIUS_TOLERANCE = 0.05F;

    private final List<Entry<R>> entries = new ArrayList<>(CAPACITY);
    private boolean baseValid, overlayValid;
    private long lastCaptureNs, baseRevision, overlayRevision, sequence;

    public MenuBlurCache() {
        for (int i = 0; i < CAPACITY; i++) entries.add(new Entry<>(i));
    }

    public boolean needsCapture(long now) {
        return !baseValid || now - lastCaptureNs >= CAPTURE_INTERVAL_NS;
    }

    public void captured(long now) {
        baseValid = true;
        lastCaptureNs = now;
        baseRevision++;
    }

    public boolean hasOverlay() { return overlayValid; }

    public void capturedOverlay() {
        overlayValid = true;
        overlayRevision++;
    }

    public void invalidate() {
        baseValid = overlayValid = false;
        for (Entry<R> entry : entries) {
            entry.valid = false;
            entry.region = null;
        }
    }

    /** Null means full surface. Match exact bounds, even when two old half-pixel hashes coincide. */
    public Entry<R> select(R region, boolean overlay, float radius) {
        if (overlay ? !overlayValid : !baseValid) throw new IllegalStateException("Menu blur source was not captured");
        long revision = overlay ? overlayRevision : baseRevision;
        Entry<R> target = entries.getFirst();
        for (int i = 0; i < entries.size(); i++) {
            Entry<R> entry = entries.get(i);
            if (entry.valid && entry.overlay == overlay && Objects.equals(entry.region, region)) {
                if (entry.sourceRevision == revision && Math.abs(entry.radius - radius) < RADIUS_TOLERANCE) {
                    entry.lastUse = ++sequence;
                    return entry;
                }
                target = entry;
                break;
            }
            if (target.valid && (!entry.valid || entry.lastUse < target.lastUse)) target = entry;
        }
        // Publishing is deferred until the GPU pass succeeds. On failure a retry must redraw.
        target.valid = false;
        target.overlay = overlay;
        target.region = region;
        target.radius = radius;
        target.sourceRevision = revision;
        target.lastUse = ++sequence;
        return target;
    }

    public static final class Entry<R> {
        private final int index;
        private R region;
        private boolean overlay, valid;
        private float radius;
        private long lastUse, sourceRevision, lastRefreshNs;

        private Entry(int index) { this.index = index; }
        public int index() { return index; }
        public boolean valid() { return valid; }
        public long sourceRevision() { return sourceRevision; }
        public long lastRefreshNs() { return lastRefreshNs; }

        public void prepared(long now) {
            lastRefreshNs = now;
            valid = true;
        }
    }
}
