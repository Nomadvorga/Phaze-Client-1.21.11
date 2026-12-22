package vorga.phazeclient.api.system.hud;

/** Editing input never forces every-frame recapture of otherwise settled HUDs. */
public final class HudRefreshPolicy {
    private HudRefreshPolicy() {}

    public static int batch(int configured, boolean blur, int blurFps) {
        return Math.max(clamp(configured), blur ? Math.max(120, clamp(blurFps)) : 1);
    }

    public static int edited(int configured, boolean blur, int blurFps) {
        return Math.max(clamp(configured), blur ? clamp(blurFps) : 1);
    }

    private static int clamp(int fps) { return Math.max(1, Math.min(360, fps)); }
}
