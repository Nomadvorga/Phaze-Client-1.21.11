package vorga.phazeclient.implement.menu;

/** Geometry of the last painted panorama list, in overlay coordinates. Owned by one screen. */
final class PanoramaGrid {
    static final int COLUMNS = 4;
    private int count;
    private float centerX;
    private float width;
    private float height;
    private float gap;
    private float scroll;
    private float inset;
    private float deleteSize;
    private float left;
    private float top;
    private float right;
    private float bottom;

    void update(float panelX, float panelWidth, float viewportY, float viewportHeight, float scale,
                float cardWidth, float cardHeight, float cardGap, int count, float scroll) {
        this.count = count;
        centerX = panelX + panelWidth * 0.5F;
        width = cardWidth;
        height = cardHeight;
        gap = cardGap;
        this.scroll = scroll;
        inset = 6.0F * scale;
        deleteSize = 11.0F * scale;
        left = panelX + 8.0F * scale;
        right = panelX + panelWidth - 8.0F * scale;
        top = viewportY;
        bottom = viewportY + viewportHeight;
    }

    static int rows(int count) {
        return (count + COLUMNS - 1) / COLUMNS;
    }

    float left() { return left; }
    float top() { return top; }
    float right() { return right; }
    float bottom() { return bottom; }

    boolean contains(float x, float y) {
        return x >= left && x < right && y >= top && y < bottom;
    }

    float rowY(int row) {
        return top + row * (height + gap) - scroll;
    }

    private float rowX(int row) {
        int columns = Math.min(COLUMNS, count - row * COLUMNS);
        return centerX - (columns * width + (columns - 1) * gap) * 0.5F;
    }

    float cardX(int index) {
        return rowX(index / COLUMNS) + index % COLUMNS * (width + gap);
    }

    int indexAt(float x, float y) {
        if (count == 0 || !contains(x, y)) return -1;
        int row = (int) ((y - top + scroll) / (height + gap));
        if (row < 0 || row >= rows(count)) return -1;
        float cardY = rowY(row);
        if (y < cardY || y >= cardY + height) return -1;
        int start = row * COLUMNS;
        int end = Math.min(start + COLUMNS, count);
        for (int index = start; index < end; index++) {
            float cardX = cardX(index);
            if (x >= cardX && x < cardX + width) return index;
        }
        return -1;
    }

    float deleteSize() { return deleteSize; }
    float deleteX(float cardX) { return cardX + width - deleteSize - inset; }
    float deleteY(float cardY) { return cardY + inset; }

    boolean onDelete(int index, float x, float y) {
        if (index < 0 || index >= count || !contains(x, y)) return false;
        float dx = x - deleteX(cardX(index));
        float dy = y - deleteY(rowY(index / COLUMNS));
        return dx >= 0.0F && dx < deleteSize && dy >= 0.0F && dy < deleteSize;
    }
}
