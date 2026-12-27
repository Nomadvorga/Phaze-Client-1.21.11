package vorga.phazeclient.implement.cosmetics;

import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticEntry;
import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The chosen model overrides its slot. Other visible slots follow the immutable equipped snapshot. */
final class CosmeticPreviewOutfit {
    private long generation;
    private CosmeticEntry selected;
    private Map<CosmeticType, String> equipped;
    private List<Slot> visible = List.of();

    private record Slot(String id, Object model) { }

    Object key(CosmeticModelCache<?> models, CosmeticEntry selection, Map<CosmeticType, String> outfit) {
        if (generation == models.generation() && selected == selection && equipped == outfit) return visible;
        var slots = new ArrayList<Slot>(outfit.size() + 1);
        if (selection != null) slots.add(new Slot(selection.name(), models.get(selection.name())));
        for (var entry : outfit.entrySet()) {
            if (selection != null && selection.type() == entry.getKey()) continue;
            String id = entry.getValue();
            slots.add(new Slot(id, models.get(id)));
        }
        generation = models.generation();
        selected = selection;
        equipped = outfit;
        if (!visible.equals(slots)) visible = List.copyOf(slots);
        return visible;
    }

    void clear() {
        equipped = null;
        selected = null;
        visible = List.of();
    }
}
