package vorga.phazeclient.api.system.hud;

public final class HudRefreshPolicy {
    public static final int DEFAULT_HZ = 120;

    private HudRefreshPolicy() {}

    public static int background(int configured) {
        return Math.max(DEFAULT_HZ, clamp(configured));
    }

    public static int batch(int configured, boolean blur, int blurFps) {
        return Math.max(clamp(configured), blur ? background(blurFps) : 1);
    }

    public static int edited(int configured, boolean blur, int blurFps) {
        return batch(configured, blur, blurFps);
    }

    public static int batch(int configured, boolean blur, int blurFps, boolean animating) {
        return batch(animating ? Math.max(DEFAULT_HZ, configured) : configured, blur, blurFps);
    }

    public static int edited(int configured, boolean blur, int blurFps, boolean animating) {
        return edited(animating ? Math.max(DEFAULT_HZ, configured) : configured, blur, blurFps);
    }

    /** Equal-rate children follow every committed composition, including early invalidations. */
    public static boolean followsBatch(int layerHz, int batchHz) {
        return layerHz >= batchHz;
    }

    private static int clamp(int fps) { return Math.max(1, Math.min(360, fps)); }
}
