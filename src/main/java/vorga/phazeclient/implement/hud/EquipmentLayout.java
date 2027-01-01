package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.implement.features.modules.hud.ArmorHud;

/** Item and label coordinates in unscaled HUD units. */
record EquipmentLayout(boolean horizontal, String side, int cellWidth, int cellHeight, boolean twoLines) {
    static EquipmentLayout measure(boolean horizontal, String side, int labelWidth, boolean twoLines) {
        boolean stacked = "Top".equals(side) || "Bottom".equals(side);
        int width = labelWidth == 0 ? 16 : stacked ? Math.max(16, labelWidth + 4) : 20 + labelWidth;
        int height = stacked && labelWidth > 0 ? (twoLines ? 36 : 27) : (twoLines ? 18 : 16);
        return new EquipmentLayout(horizontal, side, width, height, twoLines);
    }

    int width(int count) { return horizontal ? cellWidth * count : cellWidth; }
    int height(int count) { return horizontal ? cellHeight : cellHeight * count; }
    private boolean left(boolean rightHalf) { return "Left".equals(side) || ("Auto".equals(side) && rightHalf); }
    int iconX(int index, boolean rightHalf) {
        int start = horizontal ? index * cellWidth : 0;
        if (cellHeight >= 27) return start + (cellWidth - 16) / 2;
        return left(rightHalf) ? start + cellWidth - 16 : start;
    }
    int iconY(int index) {
        int start = horizontal ? 0 : index * cellHeight;
        if (cellHeight >= 27) return start + ("Top".equals(side) ? cellHeight - 16 : 0);
        return start + (cellHeight - 16) / 2;
    }
    float labelX(int index, boolean rightHalf, float width) {
        int start = horizontal ? index * cellWidth : 0;
        if (cellHeight >= 27) return start + (cellWidth - width) / 2;
        return start + (left(rightHalf) ? cellWidth - 18 - width : 18);
    }
    int labelY(int index) {
        return iconY(index) + switch (side) {
            case "Top" -> 17 - cellHeight;
            case "Bottom" -> 18;
            default -> twoLines ? -1 : 4;
        };
    }

    /** Reused by the equipment pass. All positions remain in the panel's local coordinate system. */
    static final class Slots {
        private static final int BACKGROUND_INSET = 2;
        private final EquipmentLayout[] cells = new EquipmentLayout[6];
        private final int[] labelWidths = new int[6];
        private final int[] x = new int[6], y = new int[6];
        private int width, height;
        private int inset;
        private int protectionY;
        private String protection;

        void include(int index, int labelWidth) {
            labelWidths[index] = labelWidth;
        }

        void measure(MinecraftClient client, ArmorHud module, int count, int labelWidth, boolean twoLines) {
            boolean horizontal = module.horizontal.isValue();
            String side = module.labelPosition.getSelected();
            EquipmentLayout common = EquipmentLayout.measure(horizontal, side, labelWidth, twoLines);
            inset = count > 0 && module.drawsBackground() ? BACKGROUND_INSET : 0;
            width = inset;
            height = inset;
            for (int i = 0; i < count; i++) {
                int slotWidth = horizontal ? labelWidths[i] : labelWidth;
                var cell = slotWidth == labelWidth ? common : EquipmentLayout.measure(horizontal, side, slotWidth, twoLines);
                cells[i] = cell;
                x[i] = horizontal ? width : inset;
                y[i] = horizontal ? inset : height;
                width = Math.max(width, x[i] + cell.cellWidth);
                height = Math.max(height, y[i] + cell.cellHeight);
            }
            if (horizontal || labelWidth == 0 || common.cellHeight >= 27) width += inset;
            protection = module.showProtection.isValue() ? protectionText(client, module.showToughness.isValue()) : null;
            if (protection != null) {
                width = Math.max(width, Math.max(56, client.textRenderer.getWidth(protection) + 8));
                protectionY = height + 5;
                height += 18;
            }
            height += inset;
        }

        private int slotX(int index, boolean rightHalf) {
            EquipmentLayout cell = cells[index];
            if (inset > 0 && !cell.horizontal && cell.cellHeight < 27 && cell.left(rightHalf)) {
                return width - cell.cellWidth - inset;
            }
            return x[index];
        }

        int width() { return width; }
        int height() { return height; }
        int iconX(int index, boolean rightHalf) { return slotX(index, rightHalf) + cells[index].iconX(0, rightHalf); }
        int iconY(int index) { return y[index] + cells[index].iconY(0); }
        float labelX(int index, boolean rightHalf, float w) { return slotX(index, rightHalf) + cells[index].labelX(0, rightHalf, w); }
        int labelY(int index) { return y[index] + cells[index].labelY(0); }

        void drawProtection(DrawContext context, MinecraftClient client, ArmorHud module) {
            if (protection == null) return;
            int left = (width - client.textRenderer.getWidth(protection)) / 2;
            context.drawText(client.textRenderer, protection, left, protectionY, module.textColor.getColor(), module.textShadow.isValue());
        }
    }

    private static String protectionText(MinecraftClient client, boolean includeToughness) {
        var player = client.player;
        double armor = player.getArmor();
        double toughness = player.getAttributeValue(EntityAttributes.ARMOR_TOUGHNESS);
        double effective = MathHelper.clamp(armor - 10.0 / (2.0 + toughness / 4.0), armor * 0.2, 20.0);
        int protection = 0;
        for (EquipmentSlot slot : ARMOR) {
            var enchantments = player.getEquippedStack(slot).getEnchantments();
            for (var entry : enchantments.getEnchantments()) {
                if (entry.matchesKey(Enchantments.PROTECTION)) protection += enchantments.getLevel(entry);
            }
        }
        double damage = (1.0 - effective / 25.0) * (1.0 - Math.min(20, protection) / 25.0);
        String result = Math.round((1.0 - damage) * 1000) / 10.0 + "%";
        return includeToughness ? result + " +" + Math.round(toughness * 10) / 10.0 : result;
    }

    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    static void drawOverlay(DrawContext context, MinecraftClient client, ArmorHud module, ItemStack stack, int x, int y) {
        if (module.itemOverlay.isValue()) context.drawStackOverlay(client.textRenderer, stack, x, y, "");
        if (!module.itemCount.isValue()) return;
        boolean arrows = stack.isOf(Items.BOW) || stack.isOf(Items.CROSSBOW);
        if (!arrows && stack.getMaxCount() == 1) return;
        var inventory = client.player.getInventory();
        int count = 0;
        for (int i = 0; i < inventory.size(); i++) {
            var current = inventory.getStack(i);
            if (arrows ? current.isIn(ItemTags.ARROWS) : ItemStack.areItemsAndComponentsEqual(current, stack)) {
                count += current.getCount();
            }
        }
        if (count <= 1) return;
        String label = Integer.toString(count);
        context.drawText(client.textRenderer, label, x + 17 - client.textRenderer.getWidth(label), y + 9,
                module.textColor.getColor(), module.textShadow.isValue());
    }
}
