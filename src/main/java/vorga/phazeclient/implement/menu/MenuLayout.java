package vorga.phazeclient.implement.menu;

public final class MenuLayout {
    public static final float SIDEBAR_WIDTH = 100, CONTENT_INSET = 6, PANEL_GAP = 6, GRID_COLUMN_GAP = 6, GRID_ROW_GAP = 8;
    public static final float MODULE_GRID_TOP = 55.0F, MODULE_GRID_BOTTOM_PADDING = 6.0F;

    public static float moduleGridX(float menuX) {
        return menuX + SIDEBAR_WIDTH + CONTENT_INSET;
    }

    public static float moduleGridY(float menuY) {
        return menuY + MODULE_GRID_TOP;
    }

    public static float moduleGridWidth(float menuWidth) {
        return menuWidth - SIDEBAR_WIDTH - CONTENT_INSET * 2.0F;
    }

    public static float moduleGridHeight(float menuHeight) {
        return menuHeight - MODULE_GRID_TOP - MODULE_GRID_BOTTOM_PADDING;
    }

    /** Half-open hit bounds matching the module grid's scissor rectangle. */
    public static boolean containsModuleGridPoint(float menuX, float menuY, float menuWidth, float menuHeight,
                                                  double mouseX, double mouseY) {
        float left = moduleGridX(menuX);
        float top = moduleGridY(menuY);
        float gridWidth = moduleGridWidth(menuWidth);
        float gridHeight = moduleGridHeight(menuHeight);
        return gridWidth > 0.0F && gridHeight > 0.0F
                && mouseX >= left && mouseX < left + gridWidth
                && mouseY >= top && mouseY < top + gridHeight;
    }

    private MenuLayout() { }
}
