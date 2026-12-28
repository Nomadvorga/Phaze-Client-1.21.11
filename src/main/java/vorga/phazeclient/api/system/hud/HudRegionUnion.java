package vorga.phazeclient.api.system.hud;

import vorga.phazeclient.api.system.hud.HudBlurPlanner.Rect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Exact union on the integer framebuffer grid. Invoked only when geometry changes. */
final class HudRegionUnion {
    private static final Comparator<Rect> BY_LEFT = Comparator.comparingInt(Rect::x);

    private HudRegionUnion() {}

    /** Returns null for fragmented layouts. The caller chooses its own blend-safe fallback. */
    static List<Rect> compact(List<Rect> input) {
        int n = input.size();
        if (n <= 1) return List.copyOf(input);
        if (n > HudBlurPlanner.MAX_REQUESTS) return null;
        Rect[] sorted = input.toArray(Rect[]::new);
        Arrays.sort(sorted, BY_LEFT);
        int[] cuts = new int[2 * n];
        for (int i = 0; i < n; i++) {
            cuts[i * 2] = sorted[i].y();
            cuts[i * 2 + 1] = sorted[i].y() + sorted[i].height();
        }
        Arrays.sort(cuts);

        // Keep only the active strip's indices. Extending a run changes no published rectangle.
        // At most two quads per input on average, even for a hostile grid of intersecting bars.
        int[] edges = new int[2 * n * 4];
        int[] previous = new int[n], current = new int[n];
        int used = 0, previousCount = 0;
        for (int row = 1; row < cuts.length; row++) {
            int top = cuts[row - 1], bottom = cuts[row];
            if (top == bottom) continue;
            int count = 0, prior = 0, left = 0, right = 0;
            for (int i = 0; i <= n; i++) {
                Rect r = i < n ? sorted[i] : null;
                if (r != null && (r.y() > top || r.y() + r.height() <= top)) continue;
                if (right > left && (r == null || r.x() > right)) {
                    while (prior < previousCount && edges[previous[prior]] < left) prior++;
                    int index;
                    if (prior < previousCount && edges[previous[prior]] == left && edges[previous[prior] + 2] == right) {
                        index = previous[prior++];
                    } else {
                        if (used == edges.length) return null;
                        index = used;
                        used += 4;
                        edges[index] = left;
                        edges[index + 1] = top;
                        edges[index + 2] = right;
                    }
                    edges[index + 3] = bottom;
                    current[count++] = index;
                    right = left;
                }
                if (r != null) {
                    if (right == left) left = r.x();
                    right = Math.max(right, r.x() + r.width());
                }
            }
            int[] swap = previous;
            previous = current;
            current = swap;
            previousCount = count;
        }
        List<Rect> result = new ArrayList<>(used / 4);
        for (int i = 0; i < used; i += 4)
            result.add(new Rect(edges[i], edges[i + 1], edges[i + 2] - edges[i], edges[i + 3] - edges[i + 1]));
        return List.copyOf(result);
    }

    static long area(List<Rect> regions) {
        long pixels = 0;
        for (Rect r : regions) pixels += (long) r.width() * r.height();
        return pixels;
    }
}
