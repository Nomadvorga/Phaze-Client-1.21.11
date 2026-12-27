package vorga.phazeclient.implement.hud;

import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

/** Keep internal panel state package-private even for the diagnostic mixin. */
public final class HudBenchmarkLayout {
    private HudBenchmarkLayout() {}

    public static void observe(Object value) {
        if (value instanceof HudState s && s.valid) {
            HudEffectsBenchmarkProbe.layout(s.blurSlot, s.owner, s.x, s.y, s.width, s.height);
        }
    }
}
