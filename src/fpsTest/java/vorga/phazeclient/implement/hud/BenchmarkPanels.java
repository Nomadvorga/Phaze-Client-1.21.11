package vorga.phazeclient.implement.hud;

import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

/** The benchmark alone can read layout state without exposing HudState to production callers. */
public final class BenchmarkPanels {
    private BenchmarkPanels() {}

    public static int laidOut() {
        int count = 0;
        for (var module : Main.getInstance().getModuleProvider().getModules()) {
            if (module instanceof RectHudModule panel && panel.isEnabled() && CustomHudRenderer.stateFor(panel).valid) count++;
        }
        return count;
    }
}
