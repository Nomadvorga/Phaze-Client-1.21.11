package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.implement.features.modules.hud.HudContent;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Registration order controls blur identifiers. First draw order controls input priority. */
final class HudRegistry {
    @FunctionalInterface
    interface Renderer<P extends RectHudModule> {
        void draw(DrawContext context, MinecraftClient client, P panel, HudFrame frame);
    }

    private final List<HudState> drawOrder = new ArrayList<>();
    private final Map<RectHudModule, HudState> states = new IdentityHashMap<>();
    private final List<HudState> inputOrder = new ArrayList<>();
    private final List<RectHudModule> contentPanels = new ArrayList<>();
    private final List<HudState> panels = new ArrayList<>();

    // Live views are created once and keep their identity across module reloads.
    private final List<HudState> drawView = Collections.unmodifiableList(drawOrder);
    private final List<HudState> panelView = Collections.unmodifiableList(panels);
    private final List<HudState> inputView = Collections.unmodifiableList(inputOrder);
    private final List<RectHudModule> contentView = Collections.unmodifiableList(contentPanels);

    void initialize(List<Module> modules) {
        // Subtract retained instances first so they keep their measured extents.
        for (Module module : modules) {
            if (module instanceof RectHudModule panel) states.remove(panel);
        }
        for (HudState removed : states.values()) removed.releaseAnchorSpace();
        drawOrder.clear();
        states.clear();
        panels.clear();
        contentPanels.clear();
        inputOrder.clear();
        for (Module module : modules) {
            if (!(module instanceof RectHudModule panel) || states.containsKey(panel)) continue;
            state(panel).registered = true;
            if (panel instanceof HudContent) contentPanels.add(panel);
        }
        HudPanelRenderers.register(this);
    }

    <P extends RectHudModule> void bind(Class<P> type, Renderer<P> renderer) {
        bind(type, renderer, false);
    }

    <P extends RectHudModule> void bindEditor(Class<P> type, Renderer<P> renderer) {
        bind(type, renderer, true);
    }

    // Resolve types and bind the actual registered instances only when the module list changes.
    private <P extends RectHudModule> void bind(Class<P> type, Renderer<P> renderer, boolean editorOnly) {
        for (HudState state : panels) {
            if (state.owner.getClass() == type) {
                bind(state, type.cast(state.owner), renderer, editorOnly);
            }
        }
    }

    void bindContent(Renderer<RectHudModule> renderer) {
        for (RectHudModule panel : contentPanels) bind(states.get(panel), panel, renderer, false);
    }

    private <P extends RectHudModule> void bind(HudState state, P panel, Renderer<P> renderer, boolean editorOnly) {
        if (state.renderer != null) throw new IllegalStateException("Duplicate HUD renderer for " + panel.getIdentifier());
        state.renderer = (context, client, frame) -> renderer.draw(context, client, panel, frame);
        state.editorOnly = editorOnly;
        drawOrder.add(state);
    }

    boolean registered(RectHudModule owner) {
        HudState state = states.get(owner);
        return state != null && state.registered;
    }

    boolean hasEnabledPanel(boolean editing) {
        for (int i = 0; i < panels.size(); i++) {
            HudState panel = panels.get(i);
            if (panel.registered && (editing || !panel.editorOnly) && panel.owner.isEnabled()) return true;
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

    List<HudState> drawOrder() { return drawView; }
    List<HudState> panels() { return panelView; }
    List<HudState> inputOrder() { return inputView; }
    List<RectHudModule> contentPanels() { return contentView; }
}
