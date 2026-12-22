package vorga.phazeclient.implement.cosmetics;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticType;

final class CosmeticIds {
    static final String EMPTY = "p2";
    private static final Map<Integer, CosmeticsCatalog.Definition> ITEMS = CosmeticsCatalog.entries().stream()
            .collect(Collectors.toUnmodifiableMap(CosmeticsCatalog.Definition::wireId, Function.identity()));

    static String encode(Function<CosmeticType, String> selection) {
        StringBuilder result = new StringBuilder(EMPTY);
        ITEMS.values().stream().filter(item -> item.id().equals(selection.apply(item.type())))
                .mapToInt(CosmeticsCatalog.Definition::wireId).sorted()
                .forEach(id -> result.append(Integer.toHexString(id)));
        return result.toString();
    }

    static Map<CosmeticType, String> decode(String raw, boolean equipped) {
        if (!equipped || raw == null || !raw.matches("p2(?:[1-9a-d][0-9a-f]{2}){1,13}")) return Map.of();
        var result = new EnumMap<CosmeticType, String>(CosmeticType.class);
        int previous = 0;
        for (int i = EMPTY.length(); i < raw.length(); i += 3) {
            int id = Integer.parseInt(raw, i, i + 3, 16);
            if ((id >> 8) <= previous) return Map.of();
            previous = id >> 8;
            var item = ITEMS.get(id);
            if (item != null) result.put(item.type(), item.id());
        }
        return Map.copyOf(result);
    }
}
