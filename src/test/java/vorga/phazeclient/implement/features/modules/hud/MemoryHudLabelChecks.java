package vorga.phazeclient.implement.features.modules.hud;

import java.util.Locale;

public final class MemoryHudLabelChecks {
    private static final long MB = 1L << 20, GB = 1L << 30;
    private static final String[] MODES = {"Percentage", "Megabytes", "Gigabytes"};

    public static void main(String[] args) {
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US);
            rounding();
            thresholds();
            localeAndOrder();
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
        System.out.println("Memory HUD cache, rounding, color thresholds, order and locale checks passed");
    }

    private static void rounding() {
        var label = new MemoryHudLabel();
        // Every decimal halfway point from 0.05% through 99.95% and its neighboring bytes.
        for (int i = 0; i < 1000; i++) {
            boundary(label, "Percentage", (2L * i + 1) * 1000, 2_000_000, false);
        }
        for (long threshold : new long[] {MB, 123 * MB, 4096 * MB}) {
            boundary(label, "Megabytes", threshold, 8 * GB, false);
            boundary(label, "Megabytes", MB / 2, threshold, true);
        }
        for (long threshold : new long[] {GB / 8, 1005 * GB / 1000, 13 * GB / 8, 7995 * GB / 1000}) {
            boundary(label, "Gigabytes", threshold, 8 * GB, false);
            boundary(label, "Gigabytes", MB, threshold, true);
        }
        boundary(label, "Percentage", 0, GB, false);
        boundary(label, "Gigabytes", 0, GB, false);
    }

    private static void boundary(MemoryHudLabel label, String mode, long used, long max, boolean varyMax) {
        String previous = null;
        for (int delta = -1; delta <= 1; delta++) {
            String current = verify(label, varyMax ? used : used + delta, varyMax ? max + delta : max, mode, false);
            if (current.equals(previous) && current != previous) throw new AssertionError("Reformatted " + current);
            previous = current;
        }
    }

    private static void thresholds() {
        var label = new MemoryHudLabel();
        long max = 5 * MB + 400;
        for (String mode : MODES) {
            String half = verify(label, max / 2 - 1, max, mode, false);
            if (label.usage() != MemoryHudLabel.Usage.LOW) throw new AssertionError("Below 50%");
            if (verify(label, max / 2, max, mode, false) != half || label.usage() != MemoryHudLabel.Usage.MEDIUM)
                throw new AssertionError(mode + " color at 50% on a reused label");
            String high = verify(label, 3 * max / 4 - 1, max, mode, false);
            if (label.usage() != MemoryHudLabel.Usage.MEDIUM) throw new AssertionError("Below 75%");
            if (verify(label, 3 * max / 4, max, mode, false) != high || label.usage() != MemoryHudLabel.Usage.HIGH)
                throw new AssertionError(mode + " color at 75% on a reused label");
        }
    }

    private static void localeAndOrder() {
        var label = new MemoryHudLabel();
        // All three formats have zero in both numeric cache keys here.
        for (String mode : MODES) verify(label, 0, 1, mode, false);
        for (String mode : MODES) {
            for (boolean reverse : new boolean[] {false, true}) {
                for (Locale locale : new Locale[] {Locale.US, Locale.GERMANY, Locale.forLanguageTag("ar-EG")}) {
                    Locale.setDefault(Locale.Category.FORMAT, locale);
                    String text = verify(label, 1344 * MB, 4 * GB, mode, reverse);
                    if (verify(label, 1344 * MB + 1, 4 * GB + 1, mode, reverse) != text)
                        throw new AssertionError("Heap noise changed label identity for " + locale + " " + mode);
                    verify(label, 1344 * MB, 4 * GB, mode, !reverse);
                    verify(label, 1344 * MB, 4 * GB, mode, reverse);
                }
            }
        }
    }

    private static String verify(MemoryHudLabel label, long used, long max, String mode, boolean reverse) {
        String value = switch (mode) {
            case "Percentage" -> String.format("%.1f%%", used * 100.0 / max);
            case "Megabytes" -> String.format("%d/%d MB", used / MB, max / MB);
            default -> String.format("%.2f/%.2f GB", used / (double) GB, max / (double) GB);
        };
        String expected = reverse ? value + " Mem" : "Mem: " + value;
        String actual = label.sample(used, max, mode, reverse);
        if (!actual.equals(expected)) throw new AssertionError(used + "/" + max + " expected " + expected + ", got " + actual);
        return actual;
    }
}
