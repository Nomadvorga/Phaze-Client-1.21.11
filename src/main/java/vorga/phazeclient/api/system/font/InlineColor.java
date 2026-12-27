package vorga.phazeclient.api.system.font;

/** Decimal color emitted by ColorUtil.formatting. Malformed markers retain the current color. */
public final class InlineColor {
    private InlineColor() {}

    /** Reads a signed Java int without allocating a substring or throwing for user-provided text. */
    public static int rgb(String text, int start, int end) {
        if (start >= end) return -1;
        char first = text.charAt(start);
        boolean negative = first == '-';
        if (negative || first == '+') start++;
        if (start >= end) return -1;
        long limit = negative ? 2147483648L : Integer.MAX_VALUE;
        long value = 0;
        for (int i = start; i < end; i++) {
            int digit = Character.digit(text.charAt(i), 10);
            if (digit < 0) return -1;
            value = value * 10 + digit;
            if (value > limit) return -1;
        }
        return (int) (negative ? -value : value) & 0xFFFFFF;
    }
}
