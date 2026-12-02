package vorga.phazeclient.api.system.hud;

/** Cached inner/outer contours, separated by one physical pixel along the edge normal. */
public final class HudRoundedContour {
    private static final HudRoundedContour[] CACHE = new HudRoundedContour[128];
    private static final int[] NEXT = new int[32];
    public final float width, height, radius, scaleX, scaleY;
    public final int capSegments;
    private final float[] ix, ox, iy, oy;
    private int[] palette;
    private int firstColor, secondColor, colorDirection;
    private boolean animatedColors;
    private float colorOffset;
    private HudRoundedContour(float width, float height, float radius, float sx, float sy) {
        this.width = width; this.height = height; this.radius = radius; scaleX = sx; scaleY = sy;
        capSegments = Math.max(4, Math.min(64, (int) Math.ceil(2 * Math.sqrt(radius * Math.max(sx, sy)))));
        int count = capSegments * 2 + 2;
        ix = new float[count]; ox = new float[count]; iy = new float[count]; oy = new float[count];
        float min = Math.min(sx, sy), max = Math.max(sx, sy);
        float half = Math.min(0.5F, radius * min * min / max * 0.5F);
        for (int i = 0; i < count; i++) {
            boolean left = i <= capSegments;
            int step = left ? i : i - capSegments - 1;
            double angle = step * (Math.PI * 0.5 / capSegments);
            float nx = left ? -(float) Math.cos(angle) : (float) Math.sin(angle);
            float ny = left ? -(float) Math.sin(angle) : -(float) Math.cos(angle);
            if (step == 0) { nx = left ? -1 : 0; ny = left ? 0 : -1; }
            if (step == capSegments) { nx = left ? 0 : 1; ny = left ? -1 : 0; }
            float x = (left ? radius : width - radius) + nx * radius, y = radius + ny * radius;
            float length = (float) Math.hypot(nx / sx, ny / sy);
            float dx = half * nx / (sx * sx * length), dy = half * ny / (sy * sy * length);
            ix[i] = x - dx; ox[i] = x + dx; iy[i] = y - dy; oy[i] = y + dy;
        }
    }
    public static HudRoundedContour get(float width, float height, float radius, float sx, float sy) {
        sx = Math.max(0.01F, sx); sy = Math.max(0.01F, sy);
        radius = Math.min(radius, Math.min(width, height) * 0.5F);
        int hash = Float.floatToIntBits(width);
        hash = 31 * hash + Float.floatToIntBits(height); hash = 31 * hash + Float.floatToIntBits(radius);
        hash = 31 * hash + Float.floatToIntBits(sx); hash = 31 * hash + Float.floatToIntBits(sy);
        int set = (hash ^ (hash >>> 16)) & 31;
        for (int i = set * 4; i < set * 4 + 4; i++) {
            HudRoundedContour mesh = CACHE[i];
            if (mesh != null && mesh.width == width && mesh.height == height && mesh.radius == radius && mesh.scaleX == sx && mesh.scaleY == sy) return mesh;
        }
        HudRoundedContour mesh = new HudRoundedContour(width, height, radius, sx, sy);
        CACHE[set * 4 + (NEXT[set]++ & 3)] = mesh;
        return mesh;
    }
    public static void cleanup() { java.util.Arrays.fill(CACHE, null); java.util.Arrays.fill(NEXT, 0); }
    public int points() { return ix.length; }
    public int[] colors(int first, int second, int direction) {
        return colors(first, second, direction, 0, false);
    }
    public int[] colors(int first, int second, int direction, float offset, boolean animated) {
        if (palette == null || firstColor != first || secondColor != second || colorDirection != direction
                || animatedColors != animated || animated && Float.floatToIntBits(colorOffset) != Float.floatToIntBits(offset)) {
            if (palette == null) palette = new int[points() * 2];
            firstColor = first; secondColor = second; colorDirection = direction;
            animatedColors = animated; colorOffset = offset;
            for (int i = 0; i < points(); i++) {
                palette[i * 2] = HudBackgroundGeometryGradients.sample(first, second, direction, ix[i] / width, iy[i] / height, offset, animated);
                // Preserve the two paths' original arithmetic, including float rounding.
                float bottom = animated ? (height - iy[i]) / height : 1 - iy[i] / height;
                palette[i * 2 + 1] = HudBackgroundGeometryGradients.sample(first, second, direction, ix[i] / width, bottom, offset, animated);
            }
        }
        return palette;
    }
    public float innerX(int i) { return ix[i]; }
    public float outerX(int i) { return ox[i]; }
    public float innerY(int i) { return iy[i]; }
    public float outerY(int i) { return oy[i]; }
}
