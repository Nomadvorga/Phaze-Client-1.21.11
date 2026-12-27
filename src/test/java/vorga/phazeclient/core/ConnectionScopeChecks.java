package vorga.phazeclient.core;

import vorga.phazeclient.api.feature.module.ConnectionScoped;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.ModuleProvider;
import vorga.phazeclient.implement.features.modules.camera.Zoom;
import vorga.phazeclient.implement.features.modules.hud.ComboCounterHud;

public final class ConnectionScopeChecks {
    private static class Session extends Module implements ConnectionScoped {
        int resets;
        Session(String id) { super(id, ModuleCategory.OTHER); }
        @Override public void resetConnectionState() { resets++; }
    }

    private static final class Held extends Session implements ConnectionScoped.Input {
        Held() { super("held"); }
    }

    public static void main(String[] args) {
        ModuleProvider modules = new ModuleProvider();
        Session session = new Session("session");
        Held held = new Held();
        modules.register(session);
        modules.register(held);
        modules.register(held);
        try {
            modules.register(new Session("duplicate_class"));
            throw new AssertionError("Duplicate class accepted");
        } catch (IllegalArgumentException expected) {
            if (modules.getModules().size() != 2) throw new AssertionError("Partial registration");
        }
        modules.releaseInputs();
        if (held.resets != 1 || session.resets != 0) throw new AssertionError("Focus cleared unrelated state");
        modules.resetConnectionState();
        modules.resetConnectionState();
        if (held.resets != 3 || session.resets != 2 || held.isState() || session.isState()) {
            throw new AssertionError("Disabled modules must release state once per event without being toggled");
        }
        ComboCounterHud combo = ComboCounterHud.getInstance();
        modules.register(combo);
        modules.register(Zoom.getInstance());
        combo.onHitByEnemy();
        Zoom.setZoomActive(true);
        modules.releaseInputs();
        if (Zoom.isZoomActive() || combo.getComboText().equals("No Combo")) throw new AssertionError("Focus release");
        modules.resetConnectionState();
        if (!combo.getComboText().equals("No Combo")) throw new AssertionError("Combo survived the disconnect");
        System.out.println("Connection and input scope checks passed");
    }
}
