package vorga.phazeclient.implement.hud;

import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

/** Keep internal panel state package-private even for the diagnostic mixin. */
public final class HudBenchmarkLayout {
    private HudBenchmarkLayout() {}

    public static void observe(Object value) {
        observe(value, false);
    }

    // A stable FPS label can be presented without a layout callback for the entire diagnostic window.
    public static void observeCachedFps() {
        observe(CustomHudRenderer.stateFor(FpsHud.getInstance()), true);
    }

    private static void observe(Object value, boolean cached) {
        if (value instanceof HudState s && s.valid) {
            HudEffectsBenchmarkProbe.layout(s.blurSlot, s.owner, s.x, s.y, s.width, s.height, cached);
        }
    }
}
