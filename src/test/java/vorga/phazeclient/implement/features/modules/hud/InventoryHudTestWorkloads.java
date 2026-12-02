package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryWrapper;

/** Offline setup shared by Inventory HUD/vanilla inventory full-frame tests, never called while timing. */
public final class InventoryHudTestWorkloads {
    public static final int MAIN_SLOTS = 36;
    public static final int HUD_ITEMS = 27;
    public static final int FULL_MODEL_GROUPS = 9;

    private InventoryHudTestWorkloads() {}

    /** Only the 36 main slots: equipment and offhand belong to the benchmark's separate player setup. */
    public static void emptyMain(PlayerInventory inventory) {
        for (int slot = 0; slot < MAIN_SLOTS; slot++) inventory.setStack(slot, ItemStack.EMPTY);
    }

    /** Four repeated rows; every HUD row includes counts, damaged/enchanted tools, shield, clock and compass. */
    public static void fullMain(PlayerInventory inventory, RegistryWrapper.WrapperLookup registries) {
        ItemStack[] row = {
                new ItemStack(Items.STONE, 64),
                new ItemStack(Items.OAK_PLANKS, 32),
                new ItemStack(Items.DIAMOND, 16),
                new ItemStack(Items.GOLDEN_APPLE, 8),
                new ItemStack(Items.DIAMOND_SWORD),
                new ItemStack(Items.DIAMOND_PICKAXE),
                new ItemStack(Items.SHIELD),
                new ItemStack(Items.CLOCK),
                new ItemStack(Items.COMPASS)
        };
        var enchantments = registries.getOrThrow(RegistryKeys.ENCHANTMENT);
        row[4].setDamage(87);
        row[4].addEnchantment(enchantments.getOrThrow(Enchantments.SHARPNESS), 3);
        row[5].setDamage(240);
        row[5].addEnchantment(enchantments.getOrThrow(Enchantments.EFFICIENCY), 4);
        row[5].addEnchantment(enchantments.getOrThrow(Enchantments.UNBREAKING), 3);
        row[6].setDamage(60);
        for (int slot = 0; slot < MAIN_SLOTS; slot++) inventory.setStack(slot, row[slot % row.length].copy());
    }
}
