package vorga.phazeclient.api.system.hud;

public record HudCachedTransform(float x, float y, float scale, int left, int top, int right, int bottom) {
    public static HudCachedTransform capture(float x, float y, float width, float height, float scale,
                                              float padding, int framebufferWidth, int framebufferHeight) {
        return captureAnchored(x, x, y, width, height, scale, padding, framebufferWidth, framebufferHeight);
    }

    /** The model scales about its feet. Its capture rectangle still starts at the panel's left edge. */
    public static HudCachedTransform captureAnchored(float anchorX, float x, float y, float width, float height,
                                                     float scale, float padding, int framebufferWidth, int framebufferHeight) {
        if (!Float.isFinite(anchorX) || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(scale) || scale <= 0
                || !Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0
                || !Float.isFinite(padding) || padding < 0 || framebufferWidth <= 0 || framebufferHeight <= 0) return null;
        int left = Math.max(0, (int) Math.floor(x - padding));
        int top = Math.max(0, (int) Math.floor(y - padding));
        int right = Math.min(framebufferWidth, (int) Math.ceil(x + width + padding));
        int bottom = Math.min(framebufferHeight, (int) Math.ceil(y + height + padding));
        return right <= left || bottom <= top ? null : new HudCachedTransform(anchorX, y, scale, left, top, right, bottom);
    }

    public float mapX(float sourceX, float liveX, float liveScale) { return liveX + (sourceX - x) * liveScale / scale; }
    public float mapY(float sourceY, float liveY, float liveScale) { return liveY + (sourceY - y) * liveScale / scale; }
}
