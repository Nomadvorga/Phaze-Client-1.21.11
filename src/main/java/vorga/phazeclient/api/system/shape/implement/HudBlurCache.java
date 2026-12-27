package vorga.phazeclient.api.system.shape.implement;

import vorga.phazeclient.api.system.hud.HudBlurPlanner;
import vorga.phazeclient.api.system.shape.implement.Blur.BlurRegion;

/** Bounds the prepared regions by physical GPU slot and source revision. */
final class HudBlurCache {
    static final int SLOT_COUNT = 4;
    private static final int MAX_REGIONS = HudBlurPlanner.MAX_REQUESTS;
    private final BlurRegion[][] regions = new BlurRegion[SLOT_COUNT][MAX_REGIONS];
    private final BlurRegion[][] writes = new BlurRegion[SLOT_COUNT][MAX_REGIONS];
    private final int[][] modes = new int[SLOT_COUNT][MAX_REGIONS];
    private final float[][] radii = new float[SLOT_COUNT][MAX_REGIONS];
    private final int[] counts = new int[SLOT_COUNT];
    private final long[] lastUse = new long[SLOT_COUNT];
    private long revision = Long.MIN_VALUE;
    private long sequence;
    private boolean selectedPrepared;

    boolean selectedPrepared() { return selectedPrepared; }

    void invalidate() {
        revision = Long.MIN_VALUE;
        selectedPrepared = false;
        for (int i = 0; i < SLOT_COUNT; i++) {
            java.util.Arrays.fill(regions[i], 0, counts[i], null);
            java.util.Arrays.fill(writes[i], 0, counts[i], null);
            counts[i] = 0;
        }
    }

    private boolean contains(int slot, int mode, float radius, BlurRegion region) {
        for (int i = 0; i < counts[slot]; i++) {
            if (modes[slot][i] == mode && Float.floatToIntBits(radii[slot][i]) == Float.floatToIntBits(radius)
                    && regions[slot][i].contains(region)) return true;
        }
        return false;
    }

    boolean hasPrepared(int mode, float radius, BlurRegion region, long sourceRevision) {
        if (revision != sourceRevision) return false;
        for (int slot = 0; slot < regions.length; slot++) {
            if (contains(slot, mode, radius, region)) return true;
        }
        return false;
    }

    int select(int mode, float radius, BlurRegion region, BlurRegion write, long sourceRevision) {
        selectedPrepared = false;
        if (revision != sourceRevision) {
            invalidate();
            revision = sourceRevision;
        }
        int best = 0, bestOverlaps = Integer.MAX_VALUE;
        for (int slot = 0; slot < regions.length; slot++) {
            if (contains(slot, mode, radius, region)) {
                selectedPrepared = true;
                lastUse[slot] = ++sequence;
                return slot;
            }
            int overlaps = 0;
            for (int i = 0; i < counts[slot]; i++) {
                if (write.intersects(writes[slot][i])) overlaps++;
            }
            if (overlaps == 0 && counts[slot] == regions[slot].length) overlaps = 1;
            if (overlaps < bestOverlaps || (overlaps == bestOverlaps
                    && (overlaps == 0 ? counts[slot] > counts[best] : lastUse[slot] < lastUse[best]))) {
                best = slot;
                bestOverlaps = overlaps;
            }
        }
        lastUse[best] = ++sequence;
        return best;
    }

    /** A queued GUI draw can still be sampling this slot until the next batch flush. */
    boolean discardOverlapping(int slot, BlurRegion write, int incoming) {
        int kept = 0;
        for (int i = 0; i < counts[slot]; i++) {
            if (write.intersects(writes[slot][i])) continue;
            regions[slot][kept] = regions[slot][i];
            writes[slot][kept] = writes[slot][i];
            modes[slot][kept] = modes[slot][i];
            radii[slot][kept++] = radii[slot][i];
        }
        boolean needsFlush = kept < counts[slot] || kept + incoming > MAX_REGIONS;
        if (kept < counts[slot]) {
            java.util.Arrays.fill(regions[slot], kept, counts[slot], null);
            java.util.Arrays.fill(writes[slot], kept, counts[slot], null);
        }
        counts[slot] = kept;
        return needsFlush;
    }

    void remember(int slot, int mode, float radius, BlurRegion region, BlurRegion write) {
        int kept = counts[slot];
        if (kept == regions[slot].length) {
            System.arraycopy(regions[slot], 1, regions[slot], 0, --kept);
            System.arraycopy(writes[slot], 1, writes[slot], 0, kept);
            System.arraycopy(modes[slot], 1, modes[slot], 0, kept);
            System.arraycopy(radii[slot], 1, radii[slot], 0, kept);
        }
        regions[slot][kept] = region;
        writes[slot][kept] = write;
        modes[slot][kept] = mode;
        radii[slot][kept++] = radius;
        counts[slot] = kept;
    }
}
