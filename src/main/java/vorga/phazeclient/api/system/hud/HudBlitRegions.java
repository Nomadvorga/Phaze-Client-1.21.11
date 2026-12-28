package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class HudBlitRegions {
    private int width, height;
    private int[] edges = new int[64];
    private int count, publishedCount;
    private boolean changed;
    private final List<HudBlurPlanner.Rect> regions = new ArrayList<>();
    private List<HudBlurPlanner.Rect> published = List.of();

    public HudBlitRegions(int width, int height) { begin(width, height); }

    /** Start collecting physical bounds. Only changed pixels require a new union and mesh. */
    public void begin(int width, int height) {
        this.width = width;
        this.height = height;
        count = 0;
    }

    public void add(float x, float y, float w, float h, float padding) {
        int left = Math.max(0, (int) Math.floor(x - padding));
        int top = Math.max(0, (int) Math.floor(y - padding));
        int right = Math.min(width, (int) Math.ceil(x + w + padding));
        int bottom = Math.min(height, (int) Math.ceil(y + h + padding));
        if (right <= left || bottom <= top) return;
        if (count == edges.length) edges = Arrays.copyOf(edges, count * 2);
        if (!changed && (edges[count] != left || edges[count + 1] != top
                || edges[count + 2] != right || edges[count + 3] != bottom)) changed = true;
        edges[count++] = left;
        edges[count++] = top;
        edges[count++] = right;
        edges[count++] = bottom;
    }

    private void merge(int left, int top, int right, int bottom) {
        for (int i = 0; i < regions.size();) {
            var other = regions.get(i);
            if (right >= other.x() && bottom >= other.y()
                    && left <= other.x() + other.width() && top <= other.y() + other.height()) {
                left = Math.min(left, other.x());
                top = Math.min(top, other.y());
                right = Math.max(right, other.x() + other.width());
                bottom = Math.max(bottom, other.y() + other.height());
                regions.remove(i);
                i = 0;
            } else i++;
        }
        regions.add(new HudBlurPlanner.Rect(left, top, right - left, bottom - top));
    }

    public List<HudBlurPlanner.Rect> snapshot() {
        if (!changed && count == publishedCount) return published;
        regions.clear();
        for (int i = 0; i < count; i += 4) merge(edges[i], edges[i + 1], edges[i + 2], edges[i + 3]);
        published = selectRegions();
        publishedCount = count;
        changed = false;
        return published;
    }

    private List<HudBlurPlanner.Rect> selectRegions() {
        // Small gaps cost less than issuing many extra GUI vertices every display frame.
        if (regions.size() == count / 4 || count / 4 > HudBlurPlanner.MAX_REQUESTS) return List.copyOf(regions);
        var panels = new ArrayList<HudBlurPlanner.Rect>(count / 4);
        for (int i = 0; i < count; i += 4)
            panels.add(new HudBlurPlanner.Rect(edges[i], edges[i + 1], edges[i + 2] - edges[i], edges[i + 3] - edges[i + 1]));
        var exact = HudRegionUnion.compact(panels);
        if (exact != null && HudRegionUnion.area(regions) - HudRegionUnion.area(exact) > 512L * (exact.size() - regions.size()))
            return exact;
        return List.copyOf(regions);
    }
}
