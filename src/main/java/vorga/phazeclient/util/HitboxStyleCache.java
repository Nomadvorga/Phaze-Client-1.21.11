package vorga.phazeclient.util;

import net.minecraft.client.render.DrawStyle;

/** Render-thread cache for the immutable styles shared by entity hitboxes. */
public final class HitboxStyleCache {
    private final Entry normal = new Entry();
    private final Entry targeted = new Entry();

    public DrawStyle get(boolean isTargeted, int stroke, float width, boolean filled, float opacity) {
        Entry entry = isTargeted ? targeted : normal;
        int widthBits = Float.floatToRawIntBits(width);
        int opacityBits = filled ? Float.floatToRawIntBits(opacity) : 0;
        if (entry.style == null || entry.stroke != stroke || entry.widthBits != widthBits
                || entry.filled != filled || entry.opacityBits != opacityBits) {
            if (filled) {
                int alpha = Math.round(Math.max(0.0F, Math.min(1.0F, opacity)) * 255.0F);
                int fill = (alpha << 24) | (stroke & 0x00FFFFFF);
                entry.style = DrawStyle.filledAndStroked(stroke, width, fill);
            } else {
                entry.style = DrawStyle.stroked(stroke, width);
            }
            entry.stroke = stroke;
            entry.widthBits = widthBits;
            entry.filled = filled;
            entry.opacityBits = opacityBits;
        }
        return entry.style;
    }

    private static final class Entry {
        private DrawStyle style;
        private int stroke;
        private int widthBits;
        private int opacityBits;
        private boolean filled;
    }
}
