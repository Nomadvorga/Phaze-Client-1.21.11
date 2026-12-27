package vorga.phazeclient.implement.hud;

import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudCachedTransform;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

/** Native editor tests address the real owner, independent of catalog ordering. */
public final class HudStateProbe {
    private HudStateProbe() {}

    public static RectHudModule selected() {
        HudState state = CustomHudRenderer.LAYERS.selected();
        return state == null ? null : state.owner;
    }

    public static HudCachedTransform transform() { return CustomHudRenderer.LAYERS.transform(); }
    public static HudBuffer editedBuffer() { return CustomHudRenderer.LAYERS.selectedBuffer(); }

    public static boolean dragging(RectHudModule owner) {
        return CustomHudRenderer.editor().dragging(CustomHudRenderer.stateFor(owner));
    }

    public static boolean resizing(RectHudModule owner) {
        return CustomHudRenderer.editor().resizing(CustomHudRenderer.stateFor(owner));
    }

    public static float[] bounds(RectHudModule owner) {
        HudState state = CustomHudRenderer.stateFor(owner);
        return new float[]{state.x, state.y, state.width, state.height};
    }

    public static boolean localModelCapture() { return Float.isFinite(PaperDollRenderer.capturePadding(1)); }

    public static boolean valid(RectHudModule owner) { return CustomHudRenderer.stateFor(owner).valid; }
    public static float baseWidth(RectHudModule owner) { return CustomHudRenderer.stateFor(owner).baseWidth; }
    public static float baseHeight(RectHudModule owner) { return CustomHudRenderer.stateFor(owner).baseHeight; }
}
