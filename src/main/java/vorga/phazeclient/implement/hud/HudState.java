package vorga.phazeclient.implement.hud;

import vorga.phazeclient.implement.features.modules.hud.PaperDoll;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

/** One widget's render-thread state. Bounds are pixels, dimensions before scaling are panel units. */
final class HudState {
    final RectHudModule owner;
    final int blurSlot;
    float baseWidth, baseHeight;
    float x, y, width, height;
    boolean valid;
    boolean inputRegistered;
    boolean previousBlur;
    boolean backgroundInitialized;
    int backgroundColor;
    float hover;
    String cachedText;
    long cachedTextAt;

    HudState(RectHudModule owner, int blurSlot) {
        this.owner = owner;
        this.blurSlot = blurSlot;
    }

    float coordinateScale(float guiScale) {
        return owner instanceof PaperDoll ? guiScale : 1;
    }

    float pixelScale(float guiScale) {
        return owner.getRenderHudScale() * coordinateScale(guiScale);
    }

    float anchorX() {
        return owner instanceof PaperDoll ? x + width * 0.5f : x;
    }

    void measure(float guiScale) {
        float scale = owner.getRenderHudScale();
        float w = owner instanceof PaperDoll ? PaperDoll.panelWidth(scale) : baseWidth * scale;
        float h = baseHeight * scale;
        owner.setHudLayoutSize(w, h);
        float factor = coordinateScale(guiScale);
        width = w * factor;
        height = h * factor;
    }

    void syncPosition(float guiScale) {
        float factor = coordinateScale(guiScale);
        var origin = owner.hudPosition();
        x = origin.x() * factor;
        y = origin.y() * factor;
    }
}
