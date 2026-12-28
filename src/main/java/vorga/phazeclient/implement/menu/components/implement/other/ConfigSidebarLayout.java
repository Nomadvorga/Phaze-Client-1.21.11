package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.math.MathUtil;
import vorga.phazeclient.implement.menu.MenuLayout;

/** Shared geometry for clipped configuration rows and the two fixed footer buttons. */
public record ConfigSidebarLayout(float x, float y, float height) {
    static final float ROW_HEIGHT = 17.5F;
    static final float BUTTON_HEIGHT = 15.0F;
    static final float DELETE_SIZE = 5.4F;
    private static final float DELETE_WIDTH = 19.5F;
    private static final float ROW_GAP = 1.0F;

    float rowX() { return x + 5.0F; }
    float footerX() { return x + 4.0F; }
    float width() { return MenuLayout.SIDEBAR_WIDTH - 8.0F; }
    float editHudY() { return y + height - 23.0F; }
    float newConfigY() { return editHudY() - BUTTON_HEIGHT - 4.0F; }
    float deleteX() { return rowX() + width() - DELETE_WIDTH + (DELETE_WIDTH - DELETE_SIZE) / 2; }
    float deleteY(float rowY) { return rowY + (ROW_HEIGHT - DELETE_SIZE) / 2; }

    public float viewportY() { return y + MenuLayout.HEADER_HEIGHT + 8.5F; }
    public float viewportHeight() { return Math.max(0.0F, newConfigY() - 4.0F - viewportY()); }

    public static float contentHeight(int count) {
        return count <= 0 ? 0.0F : count * ROW_HEIGHT + (count - 1) * ROW_GAP;
    }

    float rowY(int index, double scroll) {
        return viewportY() + index * (ROW_HEIGHT + ROW_GAP) + (float) scroll;
    }

    public int rowAt(double mx, double my, double scroll, int count) {
        if (mx < rowX() || mx >= rowX() + width() || my < viewportY() || my >= viewportY() + viewportHeight()) return -1;
        int index = (int) Math.floor((my - viewportY() - (float) scroll) / (ROW_HEIGHT + ROW_GAP));
        if (index < 0 || index >= count) return -1;
        float top = rowY(index, scroll);
        return my >= top && my <= top + ROW_HEIGHT ? index : -1;
    }

    boolean deleteHovered(double mx, double my, float rowY) {
        return MathUtil.isHovered(mx, my, deleteX(), deleteY(rowY), DELETE_SIZE, DELETE_SIZE);
    }

    boolean buttonHovered(double mx, double my, float top) {
        return MathUtil.isHovered(mx, my, footerX(), top, width(), BUTTON_HEIGHT);
    }
}
