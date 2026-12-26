package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import vorga.phazeclient.api.feature.module.setting.implement.*;

import java.util.*;

public final class ItemTrackerHud extends RectHudModule implements HudContent {
    private static final ItemTrackerHud INSTANCE = new ItemTrackerHud();
    private static final EquipmentSlot[] EQUIPMENT = {EquipmentSlot.OFFHAND, EquipmentSlot.FEET,
            EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
    public static ItemTrackerHud getInstance() { return INSTANCE; }

    public final ValueSetting duration = new ValueSetting("Popup Duration", "Seconds to keep a change visible")
            .range(.1f, 30f).step(.1f).setValue(5);
    public final TextSetting blacklist = new TextSetting("Item Blacklist", "Comma-separated item IDs or display names").setText("");
    public final TextSetting ignored = new TextSetting("Ignore Slots", "1–41, hotbar:1, inv:1:1, offhand, boots, leggings, chestplate, helmet").setText("");
    public final ColorSetting gain = new ColorSetting("Gain Color", "Items added").value(0xFF55FF55).noAlpha();
    public final ColorSetting loss = new ColorSetting("Loss Color", "Items removed").value(0xFFFF5555).noAlpha();
    private record Count(int total, int shown) {
        Count plus(Count more) { return new Count(total + more.total, shown + more.shown); }
    }
    private record Change(String name, int amount, long expires) {}
    private static final List<Change> SAMPLE = List.of(new Change("Amethyst Shard", 3, 0), new Change("Torch", -1, 0));
    private final Map<String, Change> changes = new LinkedHashMap<>();
    private Map<String, Count> previous;
    private final Set<String> blocked = new HashSet<>();
    private final BitSet excluded = new BitSet(42);
    private Object player;
    private String lastBlacklist, lastIgnored;
    private long tick;

    private ItemTrackerHud() {
        super("item_tracker_hud", "Item Tracker", 0, 0, 1);
        background.setDefaultValue(false);
        background.reset();
        settings().remove(showBrackets);
        settings().remove(bracketColor);
        setup(new SectionSetting("Inventory Changes"), duration, gain, loss,
                new SectionSetting("Filters"), blacklist, ignored);
        pair(gain, loss);
    }
    @Override public String getIcon() { return "item_tracker_hud.png"; }
    @Override public String getDescription() { return "Shows items gained or lost from your inventory"; }
    @Override public void deactivate() { player = null; previous = null; changes.clear(); }

    static int parseSlot(String value) {
        String[] parts = value.split(":", -1);
        try {
            return switch (parts[0]) {
                case "offhand" -> 37;
                case "boots" -> 38;
                case "leggings" -> 39;
                case "chestplate" -> 40;
                case "helmet" -> 41;
                case "hotbar" -> parts.length == 2 ? valid(parts[1], 9) : -1;
                case "inv" -> parts.length == 3 ? valid(parts[1], 3) * 9 + valid(parts[2], 9) : -1;
                default -> valid(value, 41);
            };
        } catch (NumberFormatException invalid) { return -1; }
    }
    private static int valid(String text, int limit) {
        int slot = Integer.parseInt(text);
        if (slot < 1 || slot > limit) throw new NumberFormatException();
        return slot;
    }

    @Override public void tickHud(MinecraftClient client) {
        if (player != client.player || !blacklist.getText().equals(lastBlacklist) || !ignored.getText().equals(lastIgnored)) {
            deactivate();
            player = client.player;
            lastBlacklist = blacklist.getText();
            lastIgnored = ignored.getText();
            blocked.clear();
            for (String token : lastBlacklist.split(",")) blocked.add(token.strip().toLowerCase(Locale.ROOT));
            excluded.clear();
            for (String token : lastIgnored.split(",")) {
                int slot = parseSlot(token.strip().toLowerCase(Locale.ROOT));
                if (slot > 0) excluded.set(slot);
            }
        }
        if (player == null) return;
        tick++;
        changes.values().removeIf(c -> c.expires <= tick);
        if (client.currentScreen != null) return;
        var main = client.player.getInventory().getMainStacks();
        Map<String, Count> next = new LinkedHashMap<>();
        for (int i = 0; i < main.size(); i++) count(next, main.get(i), i + 1);
        for (int i = 0; i < EQUIPMENT.length; i++) count(next, client.player.getEquippedStack(EQUIPMENT[i]), 37 + i);
        if (previous != null) {
            for (String name : previous.keySet()) next.putIfAbsent(name, new Count(0, 0));
            next.forEach((name, current) -> {
                Count before = previous.getOrDefault(name, new Count(0, 0));
                if (before.total == current.total || before.shown == current.shown) return;
                Change pending = changes.get(name);
                int delta = current.shown - before.shown + (pending == null ? 0 : pending.amount);
                if (delta == 0) changes.remove(name);
                else changes.put(name, new Change(name, delta, tick + Math.round(duration.getValue() * 20)));
            });
            next.values().removeIf(c -> c.total == 0);
        }
        previous = next;
    }

    private void count(Map<String, Count> result, ItemStack stack, int slot) {
        if (stack.isEmpty()) return;
        String name = stack.getName().getString();
        var id = Registries.ITEM.getId(stack.getItem());
        if (blocked.contains(id.toString()) || blocked.contains(id.getPath()) || blocked.contains(name.toLowerCase(Locale.ROOT))) return;
        result.merge(name, new Count(stack.getCount(), excluded.get(slot) ? 0 : stack.getCount()), Count::plus);
    }
    private static String prefix(int amount) {
        int count = Math.abs(amount);
        String digits = count < 1000 ? Integer.toString(count) : String.format(Locale.ROOT, "%.2fK", count / 1000d);
        return (amount > 0 ? "[+] " : "[-] ") + digits + " ";
    }
    private Collection<Change> rows(boolean editing) { return editing && changes.isEmpty() ? SAMPLE : changes.values(); }
    @Override public Bounds measure(MinecraftClient client, boolean editing) {
        int width = 0, count = 0;
        for (Change c : rows(editing)) {
            width = Math.max(width, client.textRenderer.getWidth(prefix(c.amount) + c.name));
            if (++count == 6) break;
        }
        if (count == 0) return null;
        int extra = background.isValue() ? 8 : 0;
        return new Bounds(Math.max(90, width + extra), Math.max(25, count * 10 + extra));
    }
    @Override public void paint(DrawContext ctx, MinecraftClient client, boolean editing) {
        int x = background.isValue() ? 4 : 0, y = x;
        for (Change c : rows(editing)) {
            String prefix = prefix(c.amount);
            ctx.drawText(client.textRenderer, prefix, x, y, (c.amount > 0 ? gain : loss).getColor(), textShadow.isValue());
            ctx.drawText(client.textRenderer, c.name, x + client.textRenderer.getWidth(prefix), y, textColor.getColor(), textShadow.isValue());
            y += 10;
            if (y >= 60) break;
        }
    }
}
