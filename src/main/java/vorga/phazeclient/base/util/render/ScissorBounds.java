package vorga.phazeclient.base.util.render;

/** Fractional GUI bounds stay fractional until the final physical-pixel floor/ceil. */
public record ScissorBounds(int x, int y, int width, int height) {
    public static ScissorBounds physical(double x, double y, double width, double height,
                                         double scale, int framebufferHeight) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(width) || !Double.isFinite(height)
                || !Double.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Invalid scissor bounds");
        int left = (int) Math.floor(x * scale);
        int top = (int) Math.floor(y * scale);
        int right = width > 0 ? (int) Math.ceil((x + width) * scale) : left;
        int bottom = height > 0 ? (int) Math.ceil((y + height) * scale) : top;
        int px = Math.max(0, left);
        int py = Math.max(0, framebufferHeight - bottom);
        return new ScissorBounds(px, py, Math.max(0, right - px), Math.max(0, framebufferHeight - top - py));
    }
}
