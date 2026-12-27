package vorga.phazeclient.implement.hud;

import java.util.List;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.FpsHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.testsupport.HudEffectsBenchmarkProbe;

/** Keep internal panel state package-private even for the diagnostic mixin. */
public final class HudBenchmarkLayout {
    private HudBenchmarkLayout() {}

    // Derive the steady-state expectation for arbitrary legacy inputs. Named scenes use fixed targets.
    public static boolean smoothWorldProfile(List<Module> modules) {
        var demand = new HudCadence();
        demand.begin();
        for (Module module : modules) {
            if (module instanceof RectHudModule panel && panel.isEnabled() && !(panel instanceof BossBarHud))
                demand.include(panel, false);
        }
        return demand.smoothFrame(true, 0L);
    }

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
