package vorga.phazeclient.api.system.hud;

import java.util.ArrayList;
import java.util.List;

/** Conservative, disjoint coverage: every cached pixel is composited at most once. */
public final class HudBlitRegions {
    private final int width, height;
    private final List<HudBlurPlanner.Rect> regions = new ArrayList<>();

    public HudBlitRegions(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public void add(float x, float y, float w, float h, float padding) {
        int left = Math.max(0, (int) Math.floor(x - padding));
        int top = Math.max(0, (int) Math.floor(y - padding));
        int right = Math.min(width, (int) Math.ceil(x + w + padding));
        int bottom = Math.min(height, (int) Math.ceil(y + h + padding));
        if (right <= left || bottom <= top) return;
        for (int i = 0; i < regions.size();) {
            var other = regions.get(i);
            if (right >= other.x() && bottom >= other.y()
                    && left <= other.x() + other.width() && top <= other.y() + other.height()) {
                left = Math.min(left, other.x());
                top = Math.min(top, other.y());
                right = Math.max(right, other.x() + other.width());
                bottom = Math.max(bottom, other.y() + other.height());
                regions.remove(i);
                i = 0; // The expanded bounds may now intersect an earlier region.
            } else i++;
        }
        regions.add(new HudBlurPlanner.Rect(left, top, right - left, bottom - top));
    }

    public List<HudBlurPlanner.Rect> snapshot() { return List.copyOf(regions); }
}
