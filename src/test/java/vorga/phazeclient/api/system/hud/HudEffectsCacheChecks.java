package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.joml.Matrix4f;

/** CPU equivalence against the pre-optimization arithmetic; no window, GL or timing assertions. */
public final class HudEffectsCacheChecks {
    private static int checks;
    public static void main(String[] args) {
        planParity();
        cacheInvalidation();
        plannerReuse();
        animatedPaletteParity();
        resolveInvalidation();
        System.out.println("HUD effects cache checks passed: " + checks);
    }

    private static void planParity() {
        Random random = new Random(0x124003060L);
        HudBlurPassPlan.Cache cache = new HudBlurPassPlan.Cache();
        for (int trial = 0; trial < 1600; trial++) {
            int width = trial == 0 ? 1920 : 1 + random.nextInt(2048);
            int height = trial == 0 ? 1080 : 1 + random.nextInt(1152);
            float radius = switch (trial % 8) {
                case 0 -> 24; case 1 -> 8.001F; case 2 -> 12; case 3 -> 16;
                case 4 -> 16.001F; default -> 8.001F + random.nextFloat() * 15.999F;
            };
            List<HudBlurPlanner.Rect> regions = new ArrayList<>();
            for (int n = 0; n < 1 + trial % 17; n++) {
                int x = random.nextInt(width), y = random.nextInt(height);
                regions.add(new HudBlurPlanner.Rect(x, y, 1 + random.nextInt(width - x), 1 + random.nextInt(height - y)));
            }
            HudBlurPassPlan plan = cache.get(cache.select(width, height, radius, regions));
            List<HudBlurPassPlan.Pass> reference = reference(width, height, radius, regions);
            check(plan.passes.size() == reference.size(), "same pass count at kernel boundaries");
            for (int p = 0; p < reference.size(); p++) {
                HudBlurPassPlan.Pass actual = plan.passes.get(p), expected = reference.get(p);
                check(actual.equals(expected), "identical dimensions, guards, filtering and offsets");
                float[] vertices = actual.vertices();
                check(actual.vertexBytes() == vertices.length * Float.BYTES, "exact vertex buffer size");
                check(actual.indexCount() == actual.regions().size() * 6, "quad index count");
                int i = 0;
                for (HudBlurPlanner.Rect region : expected.regions()) {
                    float l = region.x() * 2.0F / expected.targetWidth() - 1.0F;
                    float b = region.y() * 2.0F / expected.targetHeight() - 1.0F;
                    float r = (region.x() + region.width()) * 2.0F / expected.targetWidth() - 1.0F;
                    float t = (region.y() + region.height()) * 2.0F / expected.targetHeight() - 1.0F;
                    for (float value : new float[]{l, b, 0, r, b, 0, r, t, 0, l, t, 0})
                        check(Float.floatToIntBits(vertices[i++]) == Float.floatToIntBits(value), "bit-exact uploaded positions and winding");
                }
            }
        }
    }

    /** The old runHudKawasePasses calculation, kept independent of the cached constructor. */
    private static List<HudBlurPassPlan.Pass> reference(int w, int h, float radius, List<HudBlurPlanner.Rect> regions) {
        int hw = Math.max(1, w / 2), hh = Math.max(1, h / 2), qw = Math.max(1, w / 4), qh = Math.max(1, h / 4);
        int passes = radius > 16.0F ? 2 : 1;
        float normalized = Math.clamp(radius / 24.0F, 0, 1);
        float[] offsets = new float[passes];
        for (int i = 0; i < passes; i++) {
            float t = Math.clamp((radius - 16.0F) / (24.0F - 16.0F), 0, 1);
            offsets[i] = i == 0 ? radius * 0.18F : radius * (0.18F + 0.025F + normalized * 0.015F) * (t * t * (3.0F - 2.0F * t));
        }
        List<HudBlurPlanner.Rect> output = new ArrayList<>();
        for (HudBlurPlanner.Rect region : regions) output.add(HudBlurPlanner.scale(region, w, h, hw, hh));
        List<List<HudBlurPlanner.Rect>> quarter = new ArrayList<>();
        for (int i = 0; i <= passes; i++) quarter.add(null);
        quarter.set(passes, required(output, hw, hh, qw, qh, radius * 0.10F, false));
        for (int i = passes - 1; i >= 0; i--)
            quarter.set(i, required(quarter.get(i + 1), qw, qh, qw, qh, offsets[i], true));
        List<HudBlurPassPlan.Pass> result = new ArrayList<>();
        result.add(new HudBlurPassPlan.Pass(hw, hh, qw, qh, radius * 0.14F, true, quarter.get(0)));
        for (int i = 0; i < passes; i++) result.add(new HudBlurPassPlan.Pass(qw, qh, qw, qh, offsets[i], true, quarter.get(i + 1)));
        result.add(new HudBlurPassPlan.Pass(qw, qh, hw, hh, radius * 0.10F, false, output));
        return result;
    }

    private static List<HudBlurPlanner.Rect> required(List<HudBlurPlanner.Rect> regions, int tw, int th, int sw, int sh,
                                                       float offset, boolean downsample) {
        List<HudBlurPlanner.Rect> result = new ArrayList<>();
        for (HudBlurPlanner.Rect region : regions) result.add(HudBlurPlanner.requiredSource(region, tw, th, sw, sh, offset, downsample));
        return result;
    }

    private static void cacheInvalidation() {
        HudBlurPassPlan.Cache cache = new HudBlurPassPlan.Cache();
        List<HudBlurPlanner.Rect> regions = new ArrayList<>(List.of(new HudBlurPlanner.Rect(12, 34, 56, 78)));
        int slot = cache.select(1920, 1080, 24, regions);
        HudBlurPassPlan original = cache.get(slot);
        for (int frame = 0; frame < 2000; frame++) {
            check(cache.select(1920, 1080, 24, regions) == slot && cache.get(slot) == original,
                    "warm frames and new pixel revisions reuse only immutable geometry/config");
        }
        regions.add(new HudBlurPlanner.Rect(90, 80, 70, 60));
        check(original.regions.size() == 1, "caller mutation cannot alter a compiled plan");
        check(cache.get(cache.select(1920, 1080, 24, regions)) != original, "layout change compiles fresh geometry");
        check(cache.get(cache.select(1921, 1080, 24, original.regions)) != original, "width invalidation");
        check(cache.get(cache.select(1920, 1081, 24, original.regions)) != original, "height invalidation");
        check(cache.get(cache.select(1920, 1080, 23.999F, original.regions)) != original, "radius is never quantized");
        for (int n = 0; n < HudBlurPassPlan.CACHE_CAPACITY * 3; n++) {
            cache.select(1920 + n, 1080, 24, regions);
            check(cache.select(1920, 1080, 24, original.regions) == slot, "LRU preserves the actively reused plan");
        }
        cache.clear();
        for (int n = 0; n < HudBlurPassPlan.CACHE_CAPACITY; n++) check(cache.get(n) == null, "reload/resize clears every slot");
        check(cache.get(cache.select(1920, 1080, 24, original.regions)) != original, "cleared plans cannot keep disposed GPU buffers alive");
    }

    private static void plannerReuse() {
        HudBlurPlanner planner = new HudBlurPlanner();
        for (int frame = 0; frame < 3; frame++) {
            planner.beginFrame();
            for (int i = 0; i < 17; i++) planner.remember(24, new HudBlurPlanner.Rect(i * 50, i * 25, 36, 18));
            planner.endFrame();
        }
        List<HudBlurPlanner.Group> groups = planner.groups();
        planner.beginFrame();
        for (int i = 0; i < 17; i++) planner.remember(24, new HudBlurPlanner.Rect(i * 50, i * 25, 36, 18));
        planner.endFrame();
        check(planner.groups() == groups, "unchanged 17-HUD layout reuses immutable grouping");
        planner.beginFrame(); planner.endFrame();
        check(planner.groups() == groups, "cache-hit display frame retains history without rebuilding groups");
        boolean immutable = false;
        try { groups.getFirst().regions().clear(); } catch (UnsupportedOperationException expected) { immutable = true; }
        check(immutable, "external consumers cannot poison grouping cache");
        planner.beginFrame(); planner.remember(12, new HudBlurPlanner.Rect(1, 2, 3, 4)); planner.endFrame();
        check(planner.groups() != groups && planner.groups().getFirst().radius() == 12, "live radius/layout replaces historical hints");
        planner.reset();
        check(planner.groups().isEmpty(), "reset drops grouped hints");
    }

    private static void animatedPaletteParity() {
        Random random = new Random(0xA1FA120L);
        for (int layout : new int[]{1, 3}) for (float sx : new float[]{0.5F, 1, 1.5F, 2, 3, 4}) {
            HudRoundedContour mesh = HudRoundedContour.get(160 * layout, 48 * layout, 10, sx, sx * 1.25F);
            for (int direction = 0; direction <= 6; direction++) for (int frame = 0; frame < 80; frame++) {
                int first = random.nextInt(), second = random.nextInt();
                float offset = frame / 120.0F * 4;
                for (boolean animated : new boolean[]{false, true}) {
                    int[] palette = mesh.colors(first, second, direction, offset, animated);
                    check(mesh.colors(first, second, direction, offset, animated) == palette, "palette storage is reused at exact phase");
                    for (int i = 0; i < mesh.points(); i++) {
                        float x = mesh.innerX(i), y = mesh.innerY(i);
                        int top = HudBackgroundGeometryGradients.sample(first, second, direction, x / mesh.width, y / mesh.height, offset, animated);
                        float bottomY = animated ? (mesh.height - y) / mesh.height : 1 - y / mesh.height;
                        int bottom = HudBackgroundGeometryGradients.sample(first, second, direction, x / mesh.width, bottomY, offset, animated);
                        check(palette[i * 2] == top && palette[i * 2 + 1] == bottom, "bit-exact ARGB at all shared strip/AA endpoints");
                    }
                }
            }
        }
        HudRoundedContour.cleanup();
    }

    private static void resolveInvalidation() {
        Object source = new Object(), target = new Object();
        Matrix4f pose = new Matrix4f().translate(1.25F, 2.75F, 0).scale(1.5F);
        HudBlurResolveKey key = new HudBlurResolveKey(source, target, 12, 34, 32, 2,
                10, 20, 100, 50, 1920, 1080, 960, 540, pose);
        check(key.matches(source, target, 12, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, pose), "exact warm resolve hit");
        check(!key.matches(new Object(), target, 12, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, pose), "source texture generation invalidates resolve");
        check(!key.matches(source, new Object(), 12, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, pose), "FBO target identity invalidates resolve");
        check(!key.matches(source, target, 13, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, pose), "new source pixels invalidate resolve");
        check(!key.matches(source, target, 12, 35, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, pose), "slot filter refresh invalidates resolve");
        for (int field = 0; field < 10; field++) {
            float[] values = {32, 10, 20, 100, 50, 1920, 1080, 960, 540, 2};
            values[field] += field < 5 ? 0.0001F : 1;
            check(!key.matches(source, target, 12, 34, values[0], (int) values[9], values[1], values[2], values[3], values[4],
                    (int) values[5], (int) values[6], values[7], values[8], pose), "exact radius/mode/quad/window/projection invalidation " + field);
        }
        for (int column = 0; column < 4; column++) for (int row = 0; row < 4; row++) {
            Matrix4f changed = new Matrix4f(pose);
            changed.set(column, row, changed.get(column, row) + 0.0001F);
            check(!key.matches(source, target, 12, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, changed), "all matrix elements participate without hash collisions");
        }
        Matrix4f saved = new Matrix4f(pose);
        pose.translate(50, 0, 0);
        check(key.matches(source, target, 12, 34, 32, 2, 10, 20, 100, 50, 1920, 1080, 960, 540, saved), "key owns an immutable matrix snapshot");
    }

    private static void check(boolean success, String message) {
        checks++;
        if (!success) throw new AssertionError(message);
    }
}
