package vorga.phazeclient.implement.menu;

/** Cursor positions remain UTF-16 offsets. Insertions and movement must respect code point boundaries. */
public final class TextInput {
    private TextInput() {}

    public static boolean printable(int cp) {
        return Character.isValidCodePoint(cp) && (cp < Character.MIN_SURROGATE || cp > Character.MAX_SURROGATE)
                && !Character.isISOControl(cp);
    }

    public static String filter(String input, int limit) {
        if (input == null || input.isEmpty() || limit <= 0) return "";
        var result = new StringBuilder(Math.min(limit, input.length()));
        for (int i = 0; i < input.length() && limit > 0;) {
            int cp = input.codePointAt(i);
            i += Character.charCount(cp);
            if (printable(cp)) {
                result.appendCodePoint(cp);
                limit--;
            }
        }
        return result.toString();
    }

    public static int boundary(String text, int offset) {
        int at = Math.clamp(offset, 0, text.length());
        if (at > 0 && at < text.length() && Character.isLowSurrogate(text.charAt(at))
                && Character.isHighSurrogate(text.charAt(at - 1))) return at - 1;
        return at;
    }
}
