package vorga.phazeclient.implement.features.modules.other;

import java.util.Locale;

public final class PackSearch {
    private PackSearch() {
    }

    public static boolean matches(String query, String id, String name, String description) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        return needle.isEmpty() || contains(id, needle) || contains(name, needle) || contains(description, needle);
    }

    private static boolean contains(String text, String needle) {
        return text.replaceAll("§.", "").toLowerCase(Locale.ROOT).contains(needle);
    }
}
