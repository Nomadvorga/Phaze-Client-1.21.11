package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.potion.Potion;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.GroupSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.TextSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Consumable extends RectHudModule {
    public static final Map<String, Item> ITEM_MAP = new LinkedHashMap<>();
    static {
        ITEM_MAP.put("Snowball", Items.SNOWBALL);
        ITEM_MAP.put("Egg", Items.EGG);
        ITEM_MAP.put("Wind Charge", Items.WIND_CHARGE);
        ITEM_MAP.put("Golden Apple", Items.GOLDEN_APPLE);
        ITEM_MAP.put("Enchanted Golden Apple", Items.ENCHANTED_GOLDEN_APPLE);
        ITEM_MAP.put("Arrow", Items.ARROW);
        ITEM_MAP.put("Spectral Arrow", Items.SPECTRAL_ARROW);
        ITEM_MAP.put("Tipped Arrow", Items.TIPPED_ARROW);
        ITEM_MAP.put("Totem", Items.TOTEM_OF_UNDYING);
        ITEM_MAP.put("Chorus Fruit", Items.CHORUS_FRUIT);
        ITEM_MAP.put("Ender Pearl", Items.ENDER_PEARL);
        ITEM_MAP.put("Firework Rocket", Items.FIREWORK_ROCKET);
        ITEM_MAP.put("Experience Bottle", Items.EXPERIENCE_BOTTLE);
    }

    private static final Consumable INSTANCE = new Consumable();

    public final SectionSetting itemsSection = new SectionSetting("Items");

    public final MultiSelectSetting itemTypes = new MultiSelectSetting(
            "Item Types",
            "Items to count in the inventory and both hands"
    ).value(ITEM_MAP.keySet().toArray(String[]::new)).selected("Golden Apple", "Enchanted Golden Apple", "Totem", "Ender Pearl");

    public final TextSetting extraItems = new TextSetting("Extra Items", "Comma-separated item IDs, for example bread, splash_potion@healing")
            .setMax(512).setText("");
    public final BooleanSetting grouped = new BooleanSetting("Grouped", "Use a single panel for all counters").setValue(true);
    public final BooleanSetting showZero = new BooleanSetting("Show Zero", "Keep empty counters visible").setValue(false);
    public final BooleanSetting renderIcon = new BooleanSetting("Item Icon", "Display the item next to its name").setValue(true);
    public final SelectSetting textSide = new SelectSetting("Text Side", "Choose where to draw the item name")
            .value("None", "Top", "Bottom", "Left", "Right").selected("None").visible(renderIcon::isValue);

    public final SectionSetting displaySection = new SectionSetting("Display");

    public final SelectSetting layout = new SelectSetting(
            "Layout",
            "Whether icons stack horizontally, vertically, or in a square grid"
    ).value("Line", "Column", "Table").selected("Line");

    public final BooleanSetting showCount = new BooleanSetting(
            "Show Count",
            "Display the total amount of each item"
    ).setValue(true);

    private static final class CounterOptions {
        final GroupSetting group;
        final BooleanSetting icon = new BooleanSetting("Item Icon", "Display the item").setValue(true);
        final SelectSetting side = new SelectSetting("Text Side", "Where to draw the item name")
                .value("None", "Top", "Bottom", "Left", "Right").selected("None").visible(icon::isValue);
        final ValueSetting x = new ValueSetting("Offset X", "Horizontal shift from the grid").range(-160, 160).setValue(0);
        final ValueSetting y = new ValueSetting("Offset Y", "Vertical shift from the grid").range(-160, 160).setValue(0);
        final BooleanSetting background = new BooleanSetting("Background", "Fill this counter's panel").setValue(true);
        final ColorSetting fill = new ColorSetting("Background Color", "Fill color").value(0x6F000000).visible(background::isValue);
        final BooleanSetting border = new BooleanSetting("Border", "Outline this counter").visible(background::isValue);
        final ColorSetting edge = new ColorSetting("Border Color", "Outline color").value(0x9F000000)
                .visible(() -> background.isValue() && border.isValue());
        final ValueSetting thickness = new ValueSetting("Border Thickness", "Width of the inner edge")
                .range(0.5f, 3f).step(0.5f).setValue(0.5f).visible(() -> background.isValue() && border.isValue());
        final ColorSetting text = new ColorSetting("Text Color", "Tint the label and count").value(0xFFFFFFFF).noAlpha();

        CounterOptions(String name) {
            group = new GroupSetting(name + " Counter", "Override the shared layout and colors for this counter")
                    .setValue(false).settings(icon, side, x, y, text, background, fill, border, thickness, edge);
            group.setFullWidth(true);
        }
    }

    private final Map<String, CounterOptions> counters = new LinkedHashMap<>();
    private final CounterOptions extraCounter = new CounterOptions("Extra Items");

    public static Consumable getInstance() {
        return INSTANCE;
    }

    private Consumable() {
        super("consumable", "Consumable", ModuleCategory.HUD, 320.0f, 220.0f, 1.0f);
        showBrackets.setVisible(() -> false);
        backgroundBlurRadius.setVisible(() -> grouped.isValue() && background.isValue());
        setup(itemsSection, itemTypes, extraItems,
                displaySection, grouped, layout, renderIcon, textSide, showCount, showZero,
                new SectionSetting("Item Counters"));
        pair(grouped, layout);
        pair(renderIcon, textSide);
        pair(showCount, showZero);
        for (String key : ITEM_MAP.keySet()) {
            var counter = new CounterOptions(key);
            counters.put(key, counter);
            setup(counter.group.visible(() -> !grouped.isValue() && itemTypes.isSelected(key)));
        }
        setup(extraCounter.group.visible(() -> !grouped.isValue() && !extraItems.getText().isBlank()));
    }

    @Override
    public boolean hasActiveBackgroundBlur() {
        return grouped.isValue() && super.hasActiveBackgroundBlur();
    }

    public record IconEntry(ItemStack stack, String label, String number, boolean icon, String side,
                            int color, int fill, int edge, float thickness, int width, int height, int x, int y) {
        IconEntry at(int left, int top) {
            return new IconEntry(stack, label, number, icon, side, color, fill, edge, thickness, width, height, left, top);
        }
    }
    public record Layout(List<IconEntry> entries, int baseWidth, int baseHeight) {}

    private record Tracked(ItemStack icon, RegistryEntry<Potion> potion, CounterOptions options) {
        boolean matches(ItemStack stack) {
            if (!stack.isOf(icon.getItem())) return false;
            if (potion == null) return true;
            var contents = stack.get(DataComponentTypes.POTION_CONTENTS);
            return contents != null && contents.potion().filter(potion::equals).isPresent();
        }
    }

    private final List<Tracked> tracked = new ArrayList<>();
    private List<String> previousItems = List.of();
    private String previousExtras = "";

    private void updateItems() {
        var selection = itemTypes.getSelected();
        String extras = extraItems.getText();
        if (previousItems.equals(selection) && previousExtras.equals(extras)) return;
        previousItems = List.copyOf(selection);
        previousExtras = extras;
        tracked.clear();
        for (String key : selection) {
            Item item = ITEM_MAP.get(key);
            if (item != null) tracked.add(new Tracked(new ItemStack(item), null, counters.get(key)));
        }
        for (String term : extras.toLowerCase(Locale.ROOT).split(",")) {
            String[] parts = term.trim().split("@", 2);
            Identifier id = Identifier.tryParse(parts[0]);
            if (id == null) continue;
            Item item = Registries.ITEM.getOptionalValue(id).orElse(null);
            if (item == null || item == Items.AIR) continue;
            RegistryEntry<Potion> variant = null;
            if (parts.length == 2) {
                if (item != Items.POTION && item != Items.SPLASH_POTION && item != Items.LINGERING_POTION && item != Items.TIPPED_ARROW) continue;
                Identifier potionId = Identifier.tryParse(parts[1]);
                if (potionId == null) continue;
                variant = Registries.POTION.getEntry(potionId).orElse(null);
                if (variant == null) continue;
            }
            ItemStack icon = variant == null ? new ItemStack(item) : PotionContentsComponent.createStack(item, variant);
            if (tracked.stream().noneMatch(t -> ItemStack.areItemsAndComponentsEqual(t.icon, icon))) {
                tracked.add(new Tracked(icon, variant, extraCounter));
            }
        }
    }

    private IconEntry measureEntry(MinecraftClient client, Tracked item, int count) {
        CounterOptions custom = !grouped.isValue() && item.options.group.isValue() ? item.options : null;
        boolean icon = (custom == null ? renderIcon : custom.icon).isValue();
        String side = (custom == null ? textSide : custom.side).getSelected();
        String number = showCount.isValue() ? Integer.toString(count) : "";
        String label = icon && "None".equals(side) ? "" : item.icon.getName().getString();
        if (!icon && !number.isEmpty()) label = number + " " + label;
        boolean stacked = "Top".equals(side) || "Bottom".equals(side);
        int labelWidth = client.textRenderer.getWidth(label);
        int iconWidth = Math.max(16, client.textRenderer.getWidth(number));
        int width = 4 + (!icon ? labelWidth : label.isEmpty() ? iconWidth : stacked ? Math.max(labelWidth, iconWidth) : iconWidth + 4 + labelWidth);
        int height = 4 + (!icon ? 9 : stacked ? 25 : 16);
        int color = (custom == null ? textColor : custom.text).getColor();
        int fill = 0, edge = 0, dx = 0, dy = 0;
        float thickness = 0;
        if (!grouped.isValue()) {
            if (custom != null) {
                dx = custom.x.getInt();
                dy = custom.y.getInt();
            }
            if ((custom == null ? background : custom.background).isValue()) {
                fill = custom == null ? getResolvedBackgroundColor(client) : custom.fill.getColor();
                if ((custom == null ? border : custom.border).isValue()) {
                    edge = (custom == null ? borderColor : custom.edge).getColor();
                    thickness = (custom == null ? borderThickness : custom.thickness).getValue();
                }
            }
        }
        return new IconEntry(item.icon, label, number, icon, side, color, fill, edge, thickness, width, height, dx, dy);
    }

    public Layout computeLayout(boolean chatEditing) {
        MinecraftClient client = MinecraftClient.getInstance();
        updateItems();
        List<IconEntry> entries = new ArrayList<>();
        for (Tracked item : tracked) {
            int count = 0;
            if (client.player != null) {
                var inventory = client.player.getInventory();
                for (int i = 0; i < inventory.size(); i++) {
                    ItemStack stack = inventory.getStack(i);
                    if (!stack.isEmpty() && item.matches(stack)) count += stack.getCount();
                }
            }
            if (count > 0 || showZero.isValue() || chatEditing) entries.add(measureEntry(client, item, count));
        }
        if (entries.isEmpty()) {
            if (!chatEditing) return new Layout(List.of(), 0, 0);
            entries.add(measureEntry(client, new Tracked(new ItemStack(Items.GOLDEN_APPLE), null, counters.get("Golden Apple")), 1));
        }
        int n = entries.size();
        int cols = switch (layout.getSelected()) {
            case "Table" -> (int) Math.ceil(Math.sqrt(n));
            case "Column" -> 1;
            default -> n;
        };
        int cellWidth = 0, cellHeight = 0;
        for (IconEntry entry : entries) {
            cellWidth = Math.max(cellWidth, entry.width);
            cellHeight = Math.max(cellHeight, entry.height);
        }
        int gap = grouped.isValue() ? 0 : 2;
        int minX = 0, minY = 0, maxX = 0, maxY = 0;
        for (int i = 0; i < n; i++) {
            int row = i / cols;
            int missing = cols - Math.min(cols, n - row * cols);
            var entry = entries.get(i);
            int left = (i % cols) * (cellWidth + gap) + missing * (cellWidth + gap) / 2 + (cellWidth - entry.width) / 2 + entry.x;
            int top = row * (cellHeight + gap) + (cellHeight - entry.height) / 2 + entry.y;
            entries.set(i, entry.at(left, top));
            minX = Math.min(minX, left);
            minY = Math.min(minY, top);
            maxX = Math.max(maxX, left + entry.width);
            maxY = Math.max(maxY, top + entry.height);
        }
        if (minX < 0 || minY < 0) {
            for (int i = 0; i < n; ++i) {
                var entry = entries.get(i);
                entries.set(i, entry.at(entry.x - minX, entry.y - minY));
            }
        }
        return new Layout(entries, maxX - minX, maxY - minY);
    }

    public void drawEntry(DrawContext context, MinecraftClient client, IconEntry entry) {
        int center = entry.x + entry.width / 2;
        int iconX = center - 8, iconY = entry.y + 2;
        int textX = center - client.textRenderer.getWidth(entry.label) / 2, textY = entry.y + 2;
        boolean shadow = textShadow.isValue();
        if (entry.icon) {
            switch (entry.side) {
                case "Top" -> iconY += 9;
                case "Bottom" -> textY += 16;
                case "Left" -> { iconX = entry.x + entry.width - 18; textX = entry.x + 2; textY += 4; }
                case "Right" -> { iconX = entry.x + 2; textX = entry.x + entry.width - 2 - client.textRenderer.getWidth(entry.label); textY += 4; }
            }
            context.drawItem(entry.stack, iconX, iconY);
            if (!entry.number.isEmpty()) {
                int numberX = Math.max(entry.x + 1, iconX + 17 - client.textRenderer.getWidth(entry.number));
                context.drawText(client.textRenderer, entry.number, numberX, iconY + 9, entry.color, shadow);
            }
        }
        if (!entry.label.isEmpty()) context.drawText(client.textRenderer, entry.label, textX, textY, entry.color, shadow);
    }

    @Override
    public String getDescription() {
        return "Counts consumable items in your inventory and shows them as a draggable icon grid";
    }

    @Override
    public String getIcon() {
        return "consumable.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
