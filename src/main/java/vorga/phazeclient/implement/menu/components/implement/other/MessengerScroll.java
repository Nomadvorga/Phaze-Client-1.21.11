package vorga.phazeclient.implement.menu.components.implement.other;

import static vorga.phazeclient.implement.menu.components.implement.other.MessengerLayout.*;

/** A single scroll position shared by the visible rows and their hit tests. */
final class MessengerScroll {
    double offset;

    void scroll(double amount, float step) {
        offset = Math.max(0.0D, offset - amount * step);
    }

    float clamp(int count, float step, float height, float viewport) {
        float total = count == 0 ? 0.0F : (count - 1) * step + height;
        offset = Math.max(0.0D, Math.min(Math.max(0.0D, total - viewport), offset));
        return (float) offset;
    }

    int index(double mouseX, double mouseY, float listX, float top, float listW,
                              float cardHeight, float step, float listBottom, int size) {
        if (mouseY < top) return -1;
        float shift = clamp(size, step, cardHeight, listBottom - top);
        return cardIndex(mouseX, mouseY, listX, top - shift, listW, cardHeight, step, listBottom, size);
    }
}
