package vorga.phazeclient.api.system.hud;

public final class HudBackgroundGeometry {
    private static final int SETS = 32, WAYS = 4;
    private static final HudBackgroundGeometry[] CACHE = new HudBackgroundGeometry[SETS * WAYS];
    private static final Caps[] CAP_CACHE = new Caps[SETS * WAYS];
    private static final int[] NEXT = new int[SETS], CAP_NEXT = new int[SETS];

    public final float width, height, radius, antialias;
    public final int strips, centerStart, centerEnd;
    private final float[] x0, x1, xProgress, inset, solidTop, solidBottom;
    private final boolean[] cap;

    private HudBackgroundGeometry(float width, float height, float radius, int strips, float antialias) {
        this.width = width;
        this.height = height;
        this.radius = radius;
        this.strips = strips;
        this.antialias = antialias;
        x0 = new float[strips]; x1 = new float[strips]; xProgress = new float[strips];
        inset = new float[strips]; solidTop = new float[strips]; solidBottom = new float[strips];
        cap = new boolean[strips];
        int start = strips, end = strips;
        for (int i = 0; i < strips; i++) {
            float p0 = i / (float) strips, p1 = (i + 1.0F) / strips;
            float progress = (p0 + p1) * 0.5F;
            x0[i] = p0 * width; x1[i] = p1 * width; xProgress[i] = progress;
            float distance = Math.min(progress * width, (1.0F - progress) * width);
            cap[i] = distance < radius;
            if (cap[i]) inset[i] = capInset(radius, distance);
            else { if (start == strips) start = i; end = i + 1; }
            solidTop[i] = Math.min(height - inset[i], inset[i] + antialias * 0.5F);
            solidBottom[i] = Math.max(inset[i], height - inset[i] - antialias * 0.5F);
        }
        centerStart = start; centerEnd = end;
    }

    public static HudBackgroundGeometry rounded(float width, float height, float radius, float physicalScaleX, float physicalScaleY) {
        int strips = clamp((int) Math.ceil(width * physicalScaleX * 1.5F), 48, 512);
        float aa = Math.min(radius, 1.0F / physicalScaleY);
        int set = hash(width, height, radius, strips, aa) & (SETS - 1);
        int base = set * WAYS;
        for (int i = 0; i < WAYS; i++) {
            HudBackgroundGeometry entry = CACHE[base + i];
            if (entry != null && entry.width == width && entry.height == height && entry.radius == radius
                    && entry.strips == strips && entry.antialias == aa) return entry;
        }
        HudBackgroundGeometry entry = new HudBackgroundGeometry(width, height, radius, strips, aa);
        CACHE[base + (NEXT[set]++ & (WAYS - 1))] = entry;
        return entry;
    }

    public static Caps caps(float radius, float physicalScaleX) {
        int strips = clamp((int) Math.ceil(radius * physicalScaleX * 1.5F), 8, 128);
        int set = hash(radius, 0, 0, strips, 0) & (SETS - 1);
        int base = set * WAYS;
        for (int i = 0; i < WAYS; i++) {
            Caps entry = CAP_CACHE[base + i];
            if (entry != null && entry.radius == radius && entry.strips == strips) return entry;
        }
        Caps entry = new Caps(radius, strips);
        CAP_CACHE[base + (CAP_NEXT[set]++ & (WAYS - 1))] = entry;
        return entry;
    }

    public float x0(int strip) { return x0[strip]; }
    public float x1(int strip) { return x1[strip]; }
    public float xProgress(int strip) { return xProgress[strip]; }
    public float inset(int strip) { return inset[strip]; }
    public float solidTop(int strip) { return solidTop[strip]; }
    public float solidBottom(int strip) { return solidBottom[strip]; }
    public boolean isCap(int strip) { return cap[strip]; }

    private static float capInset(float radius, float distance) {
        float dx = radius - distance;
        return radius - (float) Math.sqrt(Math.max(0.0F, radius * radius - dx * dx));
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }

    private static int hash(float width, float height, float radius, int strips, float aa) {
        int hash = Float.floatToIntBits(width);
        hash = 31 * hash + Float.floatToIntBits(height);
        hash = 31 * hash + Float.floatToIntBits(radius);
        hash = 31 * hash + strips;
        hash = 31 * hash + Float.floatToIntBits(aa);
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        return hash ^ (hash >>> 15);
    }

    public static final class Caps {
        public final float radius;
        public final int strips;
        private final float[] x0, x1, width, inset;

        private Caps(float radius, int strips) {
            this.radius = radius; this.strips = strips;
            x0 = new float[strips]; x1 = new float[strips]; width = new float[strips]; inset = new float[strips];
            for (int i = 0; i < strips; i++) {
                float p0 = i / (float) strips, p1 = (i + 1.0F) / strips;
                x0[i] = p0 * radius; x1[i] = p1 * radius; width[i] = (p1 - p0) * radius;
                inset[i] = capInset(radius, (p0 + p1) * 0.5F * radius);
            }
        }

        public float x0(int strip) { return x0[strip]; }
        public float x1(int strip) { return x1[strip]; }
        public float width(int strip) { return width[strip]; }
        public float inset(int strip) { return inset[strip]; }
    }
}
