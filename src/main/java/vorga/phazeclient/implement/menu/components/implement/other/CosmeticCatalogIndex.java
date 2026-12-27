package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticEntry;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** UI-thread index over the immutable list replaced by CosmeticsState.refreshCatalog(). */
final class CosmeticCatalogIndex {
    record CatalogItem(String id, String label, String category, String normalizedId, String normalizedLabel) {
        boolean matches(String filter, String query) {
            return ("ALL".equals(filter) || category.equals(filter)) && (query.isEmpty()
                    || normalizedId.contains(query) || normalizedLabel.contains(query));
        }
    }

    private List<CosmeticEntry> source;
    private String language;
    private List<CatalogItem> sorted = List.of();
    private final Map<String, Integer> counts = new HashMap<>();
    private String category, search;
    private boolean descending;
    private List<CatalogItem> visible = List.of();

    void refresh(List<CosmeticEntry> catalog, String locale) {
        if (source == catalog && locale.equals(language)) return;
        var items = new ArrayList<CatalogItem>(catalog.size());
        counts.clear();
        counts.put("ALL", catalog.size());
        for (CosmeticEntry entry : catalog) {
            String label = CosmeticsState.displayNameFor(entry.name());
            String group = entry.category().name();
            counts.merge(group, 1, Integer::sum);
            items.add(new CatalogItem(entry.name(), label, group, entry.name().toLowerCase(Locale.ROOT),
                    label.toLowerCase(Locale.ROOT)));
        }
        Collator collator = Collator.getInstance(Lang.EN.equals(locale) ? Locale.ENGLISH : Locale.of("ru"));
        items.sort(Comparator.comparing(CatalogItem::label, collator).thenComparing(CatalogItem::id));
        sorted = List.copyOf(items);
        source = catalog;
        language = locale;
        category = null;
    }

    int count(String group) {
        return counts.getOrDefault(group, 0);
    }

    List<CatalogItem> items(String group, String query, boolean reverse) {
        if (group.equals(category) && query.equals(search) && reverse == descending) return visible;
        String normalized = query.strip().toLowerCase(Locale.ROOT);
        List<CatalogItem> matches = "ALL".equals(group) && normalized.isEmpty() ? sorted
                : sorted.stream().filter(item -> item.matches(group, normalized)).toList();
        category = group;
        search = query;
        descending = reverse;
        visible = reverse ? matches.reversed() : matches;
        return visible;
    }
}
