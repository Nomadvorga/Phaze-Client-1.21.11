package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class HudBlurPassPlan {
    public static final int CACHE_CAPACITY = 32;
    public record Pass(int sourceWidth, int sourceHeight, int targetWidth, int targetHeight,
                       float offset, boolean downsample, List<HudBlurPlanner.Rect> regions) {
        public Pass { regions = List.copyOf(regions); }
        /** Compact only after back-propagating all bilinear sample guards. Blending is disabled. */
        public Pass compacted() {
            if (regions.size() < 2) return this;
            var union = HudRegionUnion.compact(regions);
            if (union == null || (union.size() >= regions.size() && HudRegionUnion.area(union) == HudRegionUnion.area(regions)))
                return this;
            return new Pass(sourceWidth, sourceHeight, targetWidth, targetHeight, offset, downsample, union);
        }
        public int indexCount() { return regions.size() * 6; }
        public int vertexBytes() { return regions.size() * 4 * 3 * Float.BYTES; }
        public float[] vertices() {
            float[] result = new float[regions.size() * 12];
            int at = 0;
            for (HudBlurPlanner.Rect region : regions) {
                float left = region.x() * 2.0F / targetWidth - 1.0F;
                float bottom = region.y() * 2.0F / targetHeight - 1.0F;
                float right = (region.x() + region.width()) * 2.0F / targetWidth - 1.0F;
                float top = (region.y() + region.height()) * 2.0F / targetHeight - 1.0F;
                result[at++] = left; result[at++] = bottom; result[at++] = 0;
                result[at++] = right; result[at++] = bottom; result[at++] = 0;
                result[at++] = right; result[at++] = top; result[at++] = 0;
                result[at++] = left; result[at++] = top; result[at++] = 0;
            }
            return result;
        }
    }

    public final int width, height;
    public final float radius;
    public final List<HudBlurPlanner.Rect> regions;
    public final List<Pass> passes;

    private HudBlurPassPlan(int width, int height, float radius, List<HudBlurPlanner.Rect> regions) {
        this.width = width; this.height = height; this.radius = radius;
        this.regions = List.copyOf(regions);
        int halfWidth = Math.max(1, width / 2), halfHeight = Math.max(1, height / 2);
        int quarterWidth = Math.max(1, width / 4), quarterHeight = Math.max(1, height / 4);
        int count = radius > 16.0F ? 2 : 1;
        float normalized = clamp(radius / 24.0F);
        float ramp = clamp((radius - 16.0F) / (24.0F - 16.0F));
        ramp = ramp * ramp * (3.0F - 2.0F * ramp);
        float[] offsets = new float[count];
        for (int i = 0; i < count; i++) offsets[i] = i == 0 ? radius * 0.18F
                : radius * (0.18F + 0.025F + normalized * 0.015F) * ramp;
        List<HudBlurPlanner.Rect> output = new ArrayList<>(regions.size());
        for (HudBlurPlanner.Rect region : regions)
            output.add(HudBlurPlanner.scale(region, width, height, halfWidth, halfHeight));
        List<List<HudBlurPlanner.Rect>> quarter = new ArrayList<>(count + 1);
        for (int i = 0; i <= count; i++) quarter.add(null);
        quarter.set(count, required(output, halfWidth, halfHeight, quarterWidth, quarterHeight, radius * 0.10F, false));
        for (int i = count - 1; i >= 0; i--)
            quarter.set(i, required(quarter.get(i + 1), quarterWidth, quarterHeight,
                    quarterWidth, quarterHeight, offsets[i], true));
        // Only downsample the footprint needed by the first quarter-size filter. The original
        // full-image bilinear grid is preserved even when either dimension is odd.
        List<Pass> built = new ArrayList<>(count + 3);
        built.add(new Pass(width, height, halfWidth, halfHeight, 0.0F, true,
                required(quarter.get(0), quarterWidth, quarterHeight, halfWidth, halfHeight, radius * 0.14F, true)));
        built.add(new Pass(halfWidth, halfHeight, quarterWidth, quarterHeight, radius * 0.14F, true, quarter.get(0)));
        for (int i = 0; i < count; i++)
            built.add(new Pass(quarterWidth, quarterHeight, quarterWidth, quarterHeight, offsets[i], true, quarter.get(i + 1)));
        built.add(new Pass(quarterWidth, quarterHeight, halfWidth, halfHeight, radius * 0.10F, false, List.copyOf(output)));
        passes = List.copyOf(built);
    }

    private static float clamp(float value) { return Math.max(0.0F, Math.min(1.0F, value)); }
    private static List<HudBlurPlanner.Rect> required(List<HudBlurPlanner.Rect> regions, int tw, int th,
                                                     int sw, int sh, float offset, boolean downsample) {
        List<HudBlurPlanner.Rect> result = new ArrayList<>(regions.size());
        for (HudBlurPlanner.Rect region : regions)
            result.add(HudBlurPlanner.requiredSource(region, tw, th, sw, sh, offset, downsample));
        return List.copyOf(result);
    }

    public static final class Cache {
        private final HudBlurPassPlan[] plans = new HudBlurPassPlan[CACHE_CAPACITY];
        private final long[] uses = new long[CACHE_CAPACITY];
        private long clock;
        public int select(int width, int height, float radius, List<HudBlurPlanner.Rect> regions) {
            if (width <= 0 || height <= 0 || !Float.isFinite(radius) || radius <= 8 || radius > 24
                    || regions.isEmpty() || regions.size() > HudBlurPlanner.MAX_REQUESTS)
                throw new IllegalArgumentException("Invalid HUD blur plan");
            int oldest = 0;
            for (int i = 0; i < plans.length; i++) {
                HudBlurPassPlan plan = plans[i];
                if (plan != null && plan.width == width && plan.height == height
                        && Float.floatToIntBits(plan.radius) == Float.floatToIntBits(radius) && plan.regions.equals(regions)) {
                    uses[i] = ++clock;
                    return i;
                }
                if (uses[i] < uses[oldest]) oldest = i;
            }
            HudBlurPassPlan plan = new HudBlurPassPlan(width, height, radius, regions);
            plans[oldest] = plan;
            uses[oldest] = ++clock;
            return oldest;
        }
        public HudBlurPassPlan get(int index) { return plans[index]; }
        public void clear() { Arrays.fill(plans, null); Arrays.fill(uses, 0); clock = 0; }
    }
}
