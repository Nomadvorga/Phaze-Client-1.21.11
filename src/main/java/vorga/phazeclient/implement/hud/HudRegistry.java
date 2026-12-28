package vorga.phazeclient.implement.hud;

import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Registration order controls blur identifiers. First draw order controls input priority. */
final class HudRegistry {
    private final Map<RectHudModule, HudState> states = new IdentityHashMap<>();
    private final List<HudState> inputOrder = new ArrayList<>();
    private final List<RectHudModule> contentPanels = new ArrayList<>();
    private final List<HudState> panels = new ArrayList<>();

    // Live views are created once and keep their identity across module reloads.
    private final List<HudState> panelView = Collections.unmodifiableList(panels);
    private final List<HudState> inputView = Collections.unmodifiableList(inputOrder);
    private final List<RectHudModule> contentView = Collections.unmodifiableList(contentPanels);

    void initialize(List<Module> modules) {
        states.clear();
        panels.clear();
        contentPanels.clear();
        inputOrder.clear();
        for (Module module : modules) {
            if (!(module instanceof RectHudModule panel) || states.containsKey(panel)) continue;
            state(panel);
            if (panel instanceof HudContent) contentPanels.add(panel);
        }
    }

    boolean hasEnabledPanel(boolean editing) {
        for (int i = 0; i < panels.size(); i++) {
            HudState panel = panels.get(i);
            // Vanilla renders live boss bars. This pass only owns their editor preview.
            if ((editing || !(panel.owner instanceof BossBarHud)) && panel.owner.isEnabled()) return true;
        }
        return false;
    }

    HudState state(RectHudModule owner) {
        HudState state = states.get(owner);
        if (state == null) {
            state = new HudState(owner, states.size());
            states.put(owner, state);
            panels.add(state);
        }
        return state;
    }

    void registerInput(RectHudModule owner) {
        HudState state = state(owner);
        if (!state.inputRegistered) {
            state.inputRegistered = true;
            inputOrder.add(state);
        }
    }

    List<HudState> panels() { return panelView; }
    List<HudState> inputOrder() { return inputView; }
    List<RectHudModule> contentPanels() { return contentView; }
}
