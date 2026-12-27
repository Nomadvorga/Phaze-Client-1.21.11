package vorga.phazeclient.implement.features.modules.hud;

import java.util.Locale;

/** Render-thread heap sample. Only changes to displayed units require a new string. */
final class MemoryHudLabel {
    enum Usage { LOW, MEDIUM, HIGH }

    private static final long MB = 1L << 20;
    private static final double GB = 1L << 30;
    private Usage usage;
    private long usedUnits, maxUnits;
    private String mode, text;
    private boolean reverse;
    private Locale locale;

    Usage usage() { return usage; }

    String sample(long used, long max, String mode, boolean reverse) {
        double percentage = used * 100.0 / max;
        // A threshold can be crossed without changing the rounded text.
        usage = percentage < 50 ? Usage.LOW : percentage < 75 ? Usage.MEDIUM : Usage.HIGH;
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        long amount, limit;
        switch (mode) {
            case "Percentage" -> {
                amount = rounded(percentage, 10);
                limit = 0;
            }
            case "Megabytes" -> {
                amount = used / MB;
                limit = max / MB;
            }
            default -> {
                amount = rounded(used / GB, 100);
                limit = rounded(max / GB, 100);
            }
        }
        if (amount == usedUnits && limit == maxUnits && reverse == this.reverse
                && mode.equals(this.mode) && locale.equals(this.locale)) return text;

        String value = switch (mode) {
            case "Percentage" -> String.format(locale, "%.1f%%", percentage);
            case "Megabytes" -> String.format(locale, "%d/%d MB", amount, limit);
            default -> String.format(locale, "%.2f/%.2f GB", used / GB, max / GB);
        };
        usedUnits = amount;
        maxUnits = limit;
        this.mode = mode;
        this.reverse = reverse;
        this.locale = locale;
        text = reverse ? value + " Mem" : "Mem: " + value;
        return text;
    }

    private static long rounded(double value, int scale) {
        // Compare the original value to each decimal midpoint. Scaling first can move a tie.
        double magnitude = Math.abs(value);
        long whole = (long) (magnitude * scale);
        if (magnitude >= (whole + 0.5) / scale) whole++;
        // A heap resize between Runtime reads can briefly give a negative value, even -0.0 when formatted.
        return value < 0 ? ~whole : whole;
    }
}
