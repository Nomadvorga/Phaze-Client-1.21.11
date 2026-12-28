package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.math.MathUtil;

/** An immutable layout shared by drawing, hover tests and input at the current menu bounds. */
final class CosmeticLayout {
    private CosmeticLayout() { }

    static final float UNIT = 4.0F;
    private static final float SORT_WIDTH = 39.5F;
    static final float GAP = UNIT * 2.0F;
    static final float INSET = UNIT * 3.0F;
    private static final float HEADER_OFFSET = 44.0F;
    private static final float CATEGORY_HEIGHT = UNIT * 5.0F;
    private static final float ACTION_HEIGHT = UNIT * 5.0F;
    static final float CARD_GAP = 4.0F;
    static final float CARD_CAPTION_HEIGHT = 16.0F;
    private static final float ITEM_PICKER_REDUCTION = 1.11F;

    static Layout compute(float x, float y, float width, float height, int categoryCount) {
        float contentX = x + INSET;
        float contentWidth = width - INSET * 2.0F;
        Rect heading = new Rect(contentX, y + HEADER_OFFSET, contentWidth, INSET);
        float bodyTop = heading.bottom() + UNIT;
        float bodyHeight = y + height - INSET - bodyTop;
        float previewWidth = contentWidth * 0.285F;
        float categoryWidth = contentWidth * 0.185F;
        Rect categories = new Rect(contentX, bodyTop, categoryWidth, bodyHeight);
        Rect panel = new Rect(contentX + contentWidth - previewWidth, bodyTop, previewWidth, bodyHeight - ACTION_HEIGHT - GAP);
        float catalogX = categories.right() + GAP;
        float catalogWidth = panel.x - GAP - catalogX;
        Rect catalog = new Rect(catalogX, bodyTop, catalogWidth, bodyHeight);
        int columns = 2;
        float cardWidth = (catalogWidth - CARD_GAP * (columns - 1)) / columns;
        float controlsX = panel.x + INSET;
        float controlsWidth = panel.width - INSET * 2.0F;
        Rect outfit = new Rect(panel.x, panel.y, panel.width, 16);
        Rect name = new Rect(controlsX, panel.bottom() - 16, controlsWidth, 12);
        Rect action = new Rect(panel.x, panel.bottom() + GAP, panel.width, ACTION_HEIGHT);
        float playerTop = outfit.bottom() + 16;
        float playerBottom = name.y - 16;
        Rect playerViewport = new Rect(panel.x + UNIT, playerTop, panel.width - GAP, playerBottom - playerTop);
        float previewScale = Math.min(56.0F, Math.min((playerViewport.height - GAP) / 2.0F,
                (playerViewport.width - GAP) / 2.4F));
        float previewBottom = Math.min(
                playerViewport.centerY() + previewScale * 1.45F,
                playerViewport.bottom() - GAP
        );
        return new Layout(x, y, width, height, categoryCount,
                heading, panel, categories, catalog, name, playerViewport,
                action,
                columns, cardWidth, cardWidth * 0.78F + CARD_CAPTION_HEIGHT, previewScale, previewBottom,
                new Rect(catalogX, heading.y - 2, catalogWidth - SORT_WIDTH - UNIT, 16),
                new Rect(catalogX + catalogWidth - SORT_WIDTH, heading.y - 2.5F, SORT_WIDTH, 17),
                new Rect(panel.right() - 22, outfit.bottom() + 8, 14, 14),
                new Rect(panel.x + 8, outfit.bottom() + 8, 14, 14), outfit
        );
    }

    record Rect(float x, float y, float width, float height) {
        float right() { return x + width; }
        float bottom() { return y + height; }
        float centerX() { return x + width / 2.0F; }
        float centerY() { return y + height / 2.0F; }
        boolean revealed(double mouseX, double mouseY, float widthFraction, float heightFraction) {
            return widthFraction >= .002F && heightFraction >= .002F && mouseX >= x && mouseY >= y
                    && mouseX < x + width * widthFraction && mouseY < y + height * heightFraction;
        }

        boolean contains(double mouseX, double mouseY) {
            return width > 0.0F && height > 0.0F && MathUtil.isHovered(mouseX, mouseY, x, y, width, height);
        }
    }

    record Layout(
            float x, float y, float width, float height, int categoryCount,
            Rect heading,
            Rect previewPanel,
            Rect categories,
            Rect catalog,
            Rect name,
            Rect playerViewport,
            Rect action,
            int columns,
            float cardWidth,
            float cardHeight,
            float previewScale,
            float previewBottom,
            Rect search,
            Rect sort,
            Rect hideEquipped,
            Rect itemPicker,
            Rect outfit
    ) {
        boolean matches(float left, float top, float w, float h) {
            return x == left && y == top && width == w && height == h;
        }

        double catalogMaxScroll(int itemCount) {
            int rows = (itemCount + columns - 1) / columns;
            float contentHeight = rows <= 0 ? 0 : rows * cardHeight + (rows - 1) * CARD_GAP;
            return Math.max(0, contentHeight - catalog.height);
        }

        Rect categoryRect(int index) {
            float row = Math.min(CATEGORY_HEIGHT + UNIT, (categories.height - 6) / categoryCount);
            return new Rect(categories.x + 3, categories.y + 3 + index * row,
                    categories.width - 6, Math.min(CATEGORY_HEIGHT, row - 1));
        }

        int firstCard(double scroll) {
            float stride = cardHeight + CARD_GAP;
            return stride <= 0 ? 0 : Math.max(0, (int) Math.floor(-scroll / stride)) * columns;
        }

        int cardLimit(double scroll, int itemCount) {
            // Include the row that touches the bottom and retain an exact rectangle check for gaps.
            float stride = cardHeight + CARD_GAP;
            return stride <= 0 ? itemCount : Math.min(itemCount,
                    ((int) Math.floor((catalog.height - scroll) / stride) + 1) * columns);
        }

        Rect cardRect(int index, double scroll) {
            return new Rect(catalog.x + (index % columns) * (cardWidth + CARD_GAP),
                    catalog.y + (index / columns) * (cardHeight + CARD_GAP) + (float) scroll,
                    cardWidth, cardHeight);
        }

        int cardAt(double mouseX, double mouseY, double scroll, int itemCount) {
            if (!catalog.contains(mouseX, mouseY)) return -1;
            int limit = cardLimit(scroll, itemCount);
            for (int i = firstCard(scroll); i < limit; i++) {
                if (cardVisualRect(i, scroll).contains(mouseX, mouseY)) return i;
            }
            return -1;
        }

        Rect cardVisualRect(int index, double scroll) {
            Rect card = cardRect(index, scroll);
            return new Rect(card.x, card.y, card.width, card.height - CARD_CAPTION_HEIGHT);
        }

        Rect thumbnailRect(Rect card) {
            return new Rect(card.x + 2, card.y + 2, card.width - 4, card.height - CARD_CAPTION_HEIGHT - 2);
        }

        Rect catalogScrollTrack() { return new Rect(catalog.right(), catalog.y, GAP, catalog.height); }
        Rect catalogScrollThumb(double maxScroll, double scroll) {
            float thumbHeight = Math.max(INSET, catalog.height * catalog.height / (catalog.height + (float) maxScroll));
            float progress = maxScroll > 0 ? (float) (-scroll / maxScroll) : 0;
            return new Rect(catalog.right(), catalog.y + (catalog.height - thumbHeight) * progress, GAP, thumbHeight);
        }

        Rect sortMenu() { return new Rect(sort.x, sort.bottom() + 2, 107, 43); }
        Rect sortOption(int index) {
            Rect menu = sortMenu();
            return new Rect(menu.x + UNIT, menu.y + UNIT + index * 18.5F, menu.width - 2 * UNIT, 16.5F);
        }
        Rect itemRail() { return new Rect(itemPicker.right() + UNIT, itemPicker.y,
                Math.min(previewPanel.right() - 26 - itemPicker.right() - UNIT, 122) / ITEM_PICKER_REDUCTION,
                14 / ITEM_PICKER_REDUCTION); }
        float itemSlotWidth() { return itemRail().width / 6; }
        Rect itemTypeRect(int index) { return new Rect(itemRail().x + index * itemSlotWidth(), itemRail().y,
                itemSlotWidth(), itemRail().height); }
        Rect itemClear() { return itemTypeRect(5); }
        Rect materialRail() { return new Rect(itemPicker.x, itemPicker.bottom() + UNIT,
                14 / ITEM_PICKER_REDUCTION, 84 / ITEM_PICKER_REDUCTION); }
        Rect materialRect(int index) { return new Rect(materialRail().x,
                materialRail().y + index * materialRail().width, materialRail().width, materialRail().width); }
    }
}
