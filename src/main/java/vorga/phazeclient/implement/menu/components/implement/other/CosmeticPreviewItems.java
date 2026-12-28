package vorga.phazeclient.implement.menu.components.implement.other;

import vorga.phazeclient.implement.cosmetics.CosmeticItemIcon;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

final class CosmeticPreviewItems {
    private static final Item[][] PREVIEW_ITEMS = {
            {Items.WOODEN_SWORD, Items.STONE_SWORD, Items.IRON_SWORD, Items.GOLDEN_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD},
            {Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.GOLDEN_PICKAXE, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE},
            {Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE, Items.GOLDEN_AXE, Items.DIAMOND_AXE, Items.NETHERITE_AXE},
            {Items.WOODEN_SHOVEL, Items.STONE_SHOVEL, Items.IRON_SHOVEL, Items.GOLDEN_SHOVEL, Items.DIAMOND_SHOVEL, Items.NETHERITE_SHOVEL},
            {Items.WOODEN_HOE, Items.STONE_HOE, Items.IRON_HOE, Items.GOLDEN_HOE, Items.DIAMOND_HOE, Items.NETHERITE_HOE}
    };

    static final int TYPES = PREVIEW_ITEMS.length;
    static final int MATERIALS = PREVIEW_ITEMS[0].length;

    // Render-only icons. The player receives its own mutable stack on selection.
    private final ItemStack[][] pickerIcons = new ItemStack[TYPES][MATERIALS];

    ItemStack icon(int type, int material) {
        ItemStack icon = pickerIcons[type][material];
        if (icon == null) pickerIcons[type][material] = icon = selection(type, material);
        return icon;
    }

    static ItemStack selection(int type, int material) {
        return new ItemStack(PREVIEW_ITEMS[type][material]);
    }

    static void draw(DrawContext context, ItemStack stack, Rect bounds, float saturation, float globalAlpha) {
        if (stack.isEmpty()) return;
        var matrix = context.getMatrices();
        matrix.pushMatrix();
        try {
            matrix.translate(bounds.centerX(), bounds.centerY());
            matrix.scale(Math.min(bounds.width(), bounds.height()) / 20f);
            CosmeticItemIcon.draw(context, stack, -8, -8, saturation, globalAlpha);
        } finally {
            matrix.popMatrix();
        }
    }
}
