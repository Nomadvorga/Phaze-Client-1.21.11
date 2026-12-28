package vorga.phazeclient.api.system.shape.implement;

import vorga.phazeclient.api.system.hud.HudBlurPlanner;
import vorga.phazeclient.api.system.hud.HudBlurPlanner.Rect;
import vorga.phazeclient.api.system.shape.implement.Blur.BlurRegion;

import java.util.ArrayList;
import java.util.List;

/** CPU-only decisions for the HUD filter. Pixel validity never crosses a screen or framebuffer change. */
final class HudBlurSchedule {
    private final Layout world = new Layout(), chat = new Layout();
    private Layout active = world;
    private final HudBlurCache cache = new HudBlurCache();
    private final HudBlurCadence cadence = new HudBlurCadence();
    private long revision;
    private boolean prepared;

    void beginFrame() { prepared = false; active.planner.beginFrame(); }
    void endFrame() { active.planner.endFrame(); }

    void selectLayout(boolean preview, boolean retainHints) {
        Layout next = preview ? chat : world;
        if (retainHints) {
            next.planner.seedIfEmpty(active.planner);
            next.planner.beginFrame();
        } else clearGeometry();
        active = next;
    }

    void clearGeometry() { world.clear(); chat.clear(); }
    void reset() { clearGeometry(); invalidatePixels(); active = world; revision = 0; }

    void invalidatePixels() {
        prepared = false;
        cache.invalidate();
        cadence.reset();
    }

    void captureFresh() { revision++; invalidatePixels(); }

    void captureLive(long now, float yaw, float pitch, double x, double y, double z) {
        prepared = false;
        cache.advance(++revision, cadence.begin(now, yaw, pitch, x, y, z));
    }

    float request(float requested, BlurRegion visible) {
        cadence.observe(requested);
        float strength = Math.min(requested, 24.0F);
        active.planner.remember(strength, visible.x(), visible.y(), visible.width(), visible.height());
        return strength;
    }

    List<Group> groups(int width, int height, int halfWidth, int halfHeight) {
        if (prepared) return List.of();
        prepared = true;
        return active.groups(width, height, halfWidth, halfHeight);
    }

    boolean retained(Group group) { return cache.retained(group.plan.radius()); }
    int find(float radius, BlurRegion region) { return cache.preparedSlot(2, radius, region, revision); }
    int select(BlurRegion write) { return cache.selectWrite(write, revision); }
    boolean discardOverlaps(int slot, BlurRegion write, int incoming) { return cache.discardOverlapping(slot, write, incoming); }

    void publish(int slot, float radius, BlurRegion region, BlurRegion write) {
        cache.remember(slot, 2, radius, region, write);
    }

    void publish(int slot, Group group) {
        for (int i = 0; i < group.regions.size(); i++)
            publish(slot, group.plan.radius(), group.regions.get(i), group.writes.get(i));
    }

    static BlurRegion writeRegion(Rect region, int width, int height, int halfWidth, int halfHeight) {
        Rect half = HudBlurPlanner.scale(region, width, height, halfWidth, halfHeight);
        return from(HudBlurPlanner.scale(half, halfWidth, halfHeight, width, height));
    }

    private static BlurRegion from(Rect r) { return new BlurRegion(r.x(), r.y(), r.width(), r.height()); }

    record Group(HudBlurPlanner.Group plan, List<BlurRegion> regions, List<BlurRegion> writes, BlurRegion union) {}

    /** Only the current geometry of each layout is kept, including while dragging a panel. */
    private static final class Layout {
        final HudBlurPlanner planner = new HudBlurPlanner();
        private List<HudBlurPlanner.Group> hints;
        private List<Group> compiled;
        private int width, height, halfWidth, halfHeight;

        void clear() { planner.reset(); hints = null; compiled = null; }

        List<Group> groups(int width, int height, int halfWidth, int halfHeight) {
            var current = planner.groups();
            if (hints == current && this.width == width && this.height == height
                    && this.halfWidth == halfWidth && this.halfHeight == halfHeight) return compiled;
            List<Group> result = new ArrayList<>(current.size());
            for (var plan : current) {
                if (plan.regions().size() <= 1) continue;
                var regions = new ArrayList<BlurRegion>(plan.regions().size());
                var writes = new ArrayList<BlurRegion>(plan.regions().size());
                BlurRegion union = null;
                for (Rect rect : plan.regions()) {
                    var write = writeRegion(rect, width, height, halfWidth, halfHeight);
                    regions.add(from(rect));
                    writes.add(write);
                    union = union == null ? write : union.union(write);
                }
                result.add(new Group(plan, List.copyOf(regions), List.copyOf(writes), union));
            }
            this.width = width;
            this.height = height;
            this.halfWidth = halfWidth;
            this.halfHeight = halfHeight;
            hints = current;
            return compiled = List.copyOf(result);
        }
    }
}
