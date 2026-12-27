package vorga.phazeclient.implement.menu.components.implement.other;

/** The input and mouse hits share one measured slice. All offsets are UTF-16 code point boundaries. */
final class MessengerTextLayout {
    record Range(int start, int end, String text) {}

    private final MessageTimeline.Width metrics;
    private String input;
    private int cursor;
    private float width, size;
    private Object font;
    private Range range;

    MessengerTextLayout(MessageTimeline.Width metrics) {
        this.metrics = metrics;
    }

    Range visible(String text, int caret, float available, float textSize, Object currentFont) {
        if (text == input && cursor == caret && width == available && size == textSize && font == currentFont) {
            return range;
        }
        int start = 0, end = text.length();
        if (!text.isEmpty() && metrics.measure(text, textSize) > available) {
            float leftBudget = caret == end ? available : available * 0.55F;
            int low = 0, high = text.codePointCount(0, caret);
            while (low < high) {
                int count = (low + high + 1) >>> 1;
                int previous = text.offsetByCodePoints(caret, -count);
                if (metrics.measure(text.substring(previous, caret), textSize) <= leftBudget) low = count;
                else high = count - 1;
            }
            start = text.offsetByCodePoints(caret, -low);
            if (caret < end) end = fittingEnd(text, start, caret, available, textSize, "");
        }
        input = text;
        cursor = caret;
        width = available;
        size = textSize;
        font = currentFont;
        return range = new Range(start, end, text.substring(start, end));
    }

    int nearest(Range visible, float target, float textSize) {
        if (target <= 0 || visible.text().isEmpty()) return visible.start();
        String text = visible.text();
        int left = fittingEnd(text, 0, 0, target, textSize, "");
        if (left == text.length()) return visible.end();
        int right = text.offsetByCodePoints(left, 1);
        float midpoint = (metrics.measure(text.substring(0, left), textSize)
                + metrics.measure(text.substring(0, right), textSize)) / 2.0F;
        return visible.start() + (target <= midpoint ? left : right);
    }

    String fitSingleLine(String text, float available, float textSize, String suffix) {
        String value = text == null ? "" : text.replace('\r', ' ').replace('\n', ' ');
        if (metrics.measure(value, textSize) <= available) return value;
        if (metrics.measure(suffix, textSize) > available) return "";
        int end = fittingEnd(value, 0, 0, available, textSize, suffix);
        return value.substring(0, end) + suffix;
    }

    private int fittingEnd(String text, int start, int minimum, float available, float textSize, String suffix) {
        int low = 0, high = text.codePointCount(minimum, text.length());
        while (low < high) {
            int count = (low + high + 1) >>> 1;
            int end = text.offsetByCodePoints(minimum, count);
            String prefix = text.substring(start, end);
            if (metrics.measure(suffix.isEmpty() ? prefix : prefix + suffix, textSize) <= available) low = count;
            else high = count - 1;
        }
        return text.offsetByCodePoints(minimum, low);
    }
}
