package vorga.phazeclient.api.system.shape.batched;

public final class GuiClipState {
    private static boolean enabled;
    private static int x, y, width, height;

    private GuiClipState() {
    }

    public static void onEnable() {
        if (enabled) return;
        enabled = true;
    }

    public static void onDisable() {
        if (!enabled) return;
        enabled = false;
    }

    public static void onBox(int boxX, int boxY, int boxWidth, int boxHeight) {
        if (enabled && x == boxX && y == boxY && width == boxWidth && height == boxHeight) return;
        x = boxX;
        y = boxY;
        width = boxWidth;
        height = boxHeight;
        enabled = true;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static int boxX() { return x; }
    public static int boxY() { return y; }
    public static int boxWidth() { return width; }
    public static int boxHeight() { return height; }
}
