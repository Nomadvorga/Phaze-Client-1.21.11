package vorga.phazeclient.implement.menu;

/** The menu fits in framebuffer pixels, while events and popups use logical coordinates. */
record MenuViewport(int width, int height, double scaleFactor, float renderScale, int viewportWidth, int viewportHeight) {
    static final double PREFERRED_OVERLAY_SCALE = 2.0D;
    static final int DEFAULT_WIDTH = 462;
    static final int DEFAULT_HEIGHT = 300;
    private static final int MIN_WIDTH = 382;
    private static final int MIN_HEIGHT = 248;
    private static final int SCREEN_MARGIN = 24;

    static MenuViewport measure(int pixelWidth, int pixelHeight, double windowScale, float zoom) {
        int framebufferWidth = Math.max(1, pixelWidth);
        int framebufferHeight = Math.max(1, pixelHeight);
        double maxScaleByWidth = framebufferWidth / (double) (MIN_WIDTH + SCREEN_MARGIN);
        double maxScaleByHeight = framebufferHeight / (double) (MIN_HEIGHT + SCREEN_MARGIN);
        double preferred = Math.min(PREFERRED_OVERLAY_SCALE, Math.min(maxScaleByWidth, maxScaleByHeight));
        int width = Math.min(DEFAULT_WIDTH, Math.max(MIN_WIDTH, (int) (framebufferWidth / preferred) - SCREEN_MARGIN));
        int height = Math.min(DEFAULT_HEIGHT, Math.max(MIN_HEIGHT, (int) (framebufferHeight / preferred) - SCREEN_MARGIN));
        double scale = Math.min(preferred, Math.min(
                framebufferWidth / (width * (double) zoom + 2),
                framebufferHeight / (height * (double) zoom + 2)));
        return new MenuViewport(width, height, scale, (float) (scale / windowScale),
                Math.max(1, (int) Math.floor(framebufferWidth / scale)),
                Math.max(1, (int) Math.floor(framebufferHeight / scale)));
    }

    static float menuCoordinate(float overlay, float pivot, float zoom) {
        return pivot + (overlay - pivot) / zoom;
    }

    static int fitPopup(double value, float size, double pivot, int viewport, double zoom) {
        double min = Math.ceil(pivot - pivot / zoom);
        double max = Math.floor(pivot + (viewport - pivot) / zoom - size);
        return (int) Math.max(min, Math.min(value, max));
    }
}
