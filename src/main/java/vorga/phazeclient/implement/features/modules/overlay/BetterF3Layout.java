package vorga.phazeclient.implement.features.modules.overlay;

/** Screen-space placement and animation, independent of the debug data source. */
final class BetterF3Layout {
    private BetterF3Layout() {}

    static final class Slide {
        private boolean opening;
        private long changedAt;
        private float origin, duration, progress;

        boolean active() { return opening || progress > 0; }

        float update(boolean show, long now, float enterSeconds, float exitSeconds) {
            if (opening != show) {
                origin = sample(now);
                changedAt = now;
                opening = show;
                duration = (show ? enterSeconds : exitSeconds) * 1_000_000_000f;
            }
            return progress = sample(now);
        }

        private float sample(long now) {
            if (!(duration > 0) || now - changedAt >= duration) return opening ? 1f : 0f;
            float t = Math.max(0f, (now - changedAt) / duration);
            return opening ? origin + (1 - origin) * t * t : origin * (1 - t) * (1 - t);
        }

        void reset() {
            opening = false;
            progress = origin = duration = 0f;
        }
    }

    record Box(int x, int y, int width, int height) {
        boolean contains(int px, int py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
    }

    static Box place(String anchor, int screenWidth, int screenHeight, int width, int height,
                     int horizontal, int vertical, float progress) {
        boolean center = anchor.endsWith("Center"), right = anchor.endsWith("Right");
        boolean bottom = anchor.startsWith("Bottom");
        int spaceX = screenWidth - width, spaceY = screenHeight - height;
        int x = center ? spaceX / 2 + horizontal : right ? spaceX - horizontal : horizontal;
        int y = bottom ? spaceY - vertical : vertical;
        x = Math.clamp(x, 0, Math.max(0, spaceX));
        y = Math.clamp(y, 0, Math.max(0, spaceY));
        if (center) y += Math.round(((bottom ? screenHeight : -height) - y) * (1 - progress));
        else x += Math.round(((right ? screenWidth : -width) - x) * (1 - progress));
        return new Box(x, y, width, height);
    }
}
