package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.GAP;

/** Wheel motion eases toward a target. Dragging the thumb moves both offsets together. */
final class CosmeticCatalogScroll {
    private double target;
    private double offset;
    private boolean dragging;
    private float grabOffset;

    double offset() { return offset; }
    boolean dragging() { return dragging; }
    void release() { dragging = false; }

    void reset() {
        target = offset = 0;
        release();
    }

    void advance(double maxScroll) {
        target = clamp(target, maxScroll);
        offset = MathUtil.interpolateSmooth(3.2D, clamp(offset, maxScroll), target);
        if (Math.abs(offset - target) < 0.01D) offset = target;
    }

    boolean wheel(double amount, double maxScroll) {
        if (maxScroll <= 0) return false;
        target = clamp(target + amount * (GAP * 4.0D), maxScroll);
        return true;
    }

    boolean grab(Layout layout, double mouseX, double mouseY, double maxScroll) {
        if (maxScroll <= 0 || !layout.catalogScrollTrack().contains(mouseX, mouseY)) return false;
        Rect thumb = layout.catalogScrollThumb(maxScroll, offset);
        grabOffset = thumb.contains(mouseX, mouseY) ? (float) mouseY - thumb.y() : thumb.height() / 2;
        dragging = true;
        drag(layout, mouseY, maxScroll);
        return true;
    }

    void drag(Layout layout, double mouseY, double maxScroll) {
        if (!dragging) return;
        Rect track = layout.catalogScrollTrack();
        float travel = track.height() - layout.catalogScrollThumb(maxScroll, offset).height();
        if (travel <= 0) return;
        double progress = Math.max(0, Math.min(1, (mouseY - track.y() - grabOffset) / travel));
        target = offset = -maxScroll * progress;
    }

    private static double clamp(double value, double maxScroll) {
        return Math.max(-maxScroll, Math.min(0.0D, value));
    }
}
