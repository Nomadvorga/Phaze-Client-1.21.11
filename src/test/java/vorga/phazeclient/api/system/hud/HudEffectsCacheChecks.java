package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.joml.Matrix4f;

public final class HudEffectsCacheChecks {
    private static int checks;
    public static void main(String[] args) {
        planParity();
        compactedCoverage();
        cacheInvalidation();
        plannerReuse();
        backgroundSettings();
        blitCoverage();
        resolveInvalidation();
        System.out.println("HUD effects cache checks passed: " + checks);
    }

    private static void compactedCoverage() {
        Random random = new Random(0x50A1D);
        int verified = 0;
        for (int trial = 0; trial < 500; trial++) {
            var input = new ArrayList<HudBlurPlanner.Rect>();
            int n = 1 + trial % 40;
            for (int i = 0; i < n; i++) {
                int x = random.nextInt(65), y = random.nextInt(37);
                input.add(new HudBlurPlanner.Rect(x, y, 1 + random.nextInt(65 - x), 1 + random.nextInt(37 - y)));
            }
            var compact = HudRegionUnion.compact(input);
            if (compact == null) continue;
            check(compact.size() <= 2 * n, "bounded union geometry");
            check(java.util.Arrays.equals(coverage(input, false), coverage(compact, true)), "union preserves every sample");
            verified++;
        }
        check(verified > 400, "ordinary layouts compact within the vertex budget");
        var bars = new ArrayList<HudBlurPlanner.Rect>();
        for (int i = 0; i < 16; i++) {
            bars.add(new HudBlurPlanner.Rect(i * 2, 0, 1, 36));
            bars.add(new HudBlurPlanner.Rect(0, i * 2, 64, 1));
        }
        check(HudRegionUnion.compact(bars) == null, "intersecting bars trigger bounded fallback");
        var fragmented = new HudBlurPassPlan.Pass(65, 37, 65, 37, 1, true, bars);
        check(fragmented.compacted() == fragmented, "fragmented blur preserves all original sample guards");
        var column = new ArrayList<HudBlurPlanner.Rect>();
        for (int i = 0; i < 17; i++) column.add(new HudBlurPlanner.Rect(12, 20 + i * 36, 150, 30));
        var cache = new HudBlurPassPlan.Cache();
        var plan = cache.get(cache.select(1920, 1080, 24, column));
        long before = 0, after = 0;
        for (var pass : plan.passes) {
            var compact = pass.compacted();
            before += HudRegionUnion.area(pass.regions());
            after += HudRegionUnion.area(compact.regions());
            check(compact.indexCount() <= pass.indexCount(), "aligned column needs no extra quads");
        }
        check(after * 2 < before, "clustered guards cover less than half the original fragments");
        System.out.println("HUD guarded fragments, synthetic 17-panel column at radius 24: " + before + " -> " + after);
        var coverage = new HudBlitRegions(1920, 1080);
        coverage.add(0, 0, 1920, 25, 0);
        coverage.add(0, 20, 30, 1060, 0);
        var split = coverage.snapshot();
        check(split.size() == 2 && HudRegionUnion.area(split) == 1920 * 25 + 30 * 1055,
                "L-shaped HUD no longer replays a full-screen transparent hole");
        check(coverage.snapshot() == split, "warm replay reuses union");
    }

    private static boolean[] coverage(List<HudBlurPlanner.Rect> regions, boolean unique) {
        boolean[] pixels = new boolean[65 * 37];
        for (var r : regions) for (int y = r.y(); y < r.y() + r.height(); y++)
            for (int x = r.x(); x < r.x() + r.width(); x++) {
                if (unique) check(!pixels[y * 65 + x], "each compacted pixel drawn once");
                pixels[y * 65 + x] = true;
            }
        return pixels;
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
        result.add(new HudBlurPassPlan.Pass(w, h, hw, hh, 0.0F, true,
                required(quarter.get(0), qw, qh, hw, hh, radius * 0.14F, true)));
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
        planner.beginFrame();
        for (int i = 0; i < 17; i++) {
            planner.remember(24, i * 50, i * 25, 36, 18);
            planner.remember(24, 0, 0, 36, 18);
        }
        planner.endFrame();
        check(planner.groups() == groups, "repeated masks preserve the identical prefix");
        planner.beginFrame();
        for (int i = 16; i >= 0; i--) planner.remember(24, i * 50, i * 25, 36, 18);
        planner.endFrame();
        check(planner.groups() != groups && planner.groups().getFirst().regions().size() == 17
                && planner.groups().getFirst().regions().getFirst().x() == 800, "changed order rebuilds the exact layout");
        groups = planner.groups();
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

    private static void backgroundSettings() {
        var legacy = new com.google.gson.JsonObject();
        legacy.addProperty("Background Preset", "Gradient");
        legacy.addProperty("Gradient Start Color", 0xFF123456);
        legacy.addProperty("Gradient End Color", 0xFFABCDEF);
        legacy.addProperty("Gradient Speed", 4);
        legacy.addProperty("Gradient Direction", "Pulse");
        legacy.addProperty("Background Opacity", 37);
        legacy.addProperty("Corner Rounding", 10);
        var migrated = HudBackgroundSettings.migrate(legacy);
        check(legacy.get("Background Preset").getAsString().equals("Gradient"), "migration leaves original profile untouched");
        check(migrated.get("Background Preset").getAsString().equals("Custom Color"), "legacy gradient becomes solid custom color");
        check(migrated.get("Custom Background Color").getAsInt() == 0xFF123456, "first gradient color is retained exactly");
        check(migrated.get("Background Opacity").getAsInt() == 37, "opacity survives migration");
        check(migrated.get("Corner Rounding").getAsInt() == 10, "displayed radius is unchanged");
        check(migrated.keySet().stream().noneMatch(key -> key.startsWith("Gradient ")), "obsolete animation settings are removed");
        check(HudBackgroundSettings.migrate(migrated) == migrated, "solid profiles need no copy or repeat conversion");
        check(HudBackgroundSettings.cornerRadius(10, 80, 28) == 5, "displayed ten renders as five");
        check(HudBackgroundSettings.cornerRadius(4, 80, 28) == 2, "radius is halved before contour clamping");
        check(HudBackgroundSettings.cornerRadius(10, 4, 3) == 1.5F, "small buttons still clamp to half the shortest side");
        check(HudBackgroundSettings.cornerRadius(0, 80, 28) == 0, "square background stays square");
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

    private static void blitCoverage() {
        Random random = new Random(0x50A1D);
        for (int trial = 0; trial < 100; trial++) {
            var coverage = new HudBlitRegions(100, 70);
            boolean[] expected = new boolean[7000];
            for (int widget = 0; widget < 20; widget++) {
                int x = random.nextInt(120) - 10, y = random.nextInt(90) - 10;
                int w = 1 + random.nextInt(20), h = 1 + random.nextInt(14);
                coverage.add(x, y, w, h, 2);
                for (int py = Math.max(0, y - 2); py < Math.min(70, y + h + 2); py++)
                    for (int px = Math.max(0, x - 2); px < Math.min(100, x + w + 2); px++) expected[py * 100 + px] = true;
            }
            int[] owners = new int[7000];
            for (var region : coverage.snapshot()) {
                check(region.x() >= 0 && region.y() >= 0 && region.x() + region.width() <= 100
                        && region.y() + region.height() <= 70, "regions stay inside framebuffer");
                for (int y = region.y(); y < region.y() + region.height(); y++)
                    for (int x = region.x(); x < region.x() + region.width(); x++) owners[y * 100 + x]++;
            }
            for (int i = 0; i < owners.length; i++) {
                check(owners[i] <= 1, "overlap never composites translucent cache twice");
                check(!expected[i] || owners[i] == 1, "every occupied pixel survives merging");
            }
        }
    }

    private static void check(boolean success, String message) {
        checks++;
        if (!success) throw new AssertionError(message);
    }
}
