package vorga.phazeclient.util;

import java.util.Arrays;

public final class HitboxRenderStats {
    private static boolean enabled;
    private static int[] entityIds = new int[64];
    private static int mainBoxes;
    private static int customStyles;
    private static int highlightedBoxes;

    private HitboxRenderStats() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        reset();
    }

    public static void reset() {
        mainBoxes = 0;
        customStyles = 0;
        highlightedBoxes = 0;
    }

    public static void recordCustomStyle() {
        if (enabled) customStyles++;
    }

    public static void recordMainBox(int entityId, boolean highlighted) {
        if (!enabled) return;
        if (mainBoxes == entityIds.length) entityIds = Arrays.copyOf(entityIds, entityIds.length * 2);
        entityIds[mainBoxes++] = entityId;
        if (highlighted) highlightedBoxes++;
    }

    public static Snapshot snapshot() {
        return new Snapshot(Arrays.copyOf(entityIds, mainBoxes), customStyles, highlightedBoxes);
    }

    public record Snapshot(int[] entityIds, int customStyles, int highlightedBoxes) {
        public int mainBoxes() {
            return entityIds.length;
        }
    }
}
