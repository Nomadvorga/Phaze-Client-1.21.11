package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.player.ItemCooldownManager;
import net.minecraft.item.ItemStack;

import java.util.Arrays;
import java.util.List;

/** Inventory-HUD-only value snapshots; deliberately retains no resolved item models. */
final class InventoryHudItems {
    static final int FIRST_SLOT = 9;
    static final int SLOT_COUNT = 27;

    final ItemStack[] stacks = new ItemStack[SLOT_COUNT];
    final boolean[] overlays = new boolean[SLOT_COUNT];
    final String[] names = new String[SLOT_COUNT];
    final int[] modelSlots = new int[SLOT_COUNT];
    final int[] occupiedSlots = new int[SLOT_COUNT];
    private final ItemStack[] values = new ItemStack[SLOT_COUNT];
    private final boolean[] staticOverlays = new boolean[SLOT_COUNT];
    int occupiedCount;
    int uniqueCount;
    long revision;
    long snapshotCopies;

    InventoryHudItems() {
        Arrays.fill(stacks, ItemStack.EMPTY);
        Arrays.fill(values, ItemStack.EMPTY);
        Arrays.fill(modelSlots, -1);
    }

    void refresh(List<ItemStack> mainStacks) {
        boolean changed = false;
        for (int i = 0; i < SLOT_COUNT; i++) {
            int slot = FIRST_SLOT + i;
            ItemStack stack = mainStacks != null && slot < mainStacks.size() ? mainStacks.get(slot) : ItemStack.EMPTY;
            if (stack == null || stack.isEmpty()) stack = ItemStack.EMPTY;
            stacks[i] = stack;
            // Identity and tick checks miss in-place damage/count/component changes.
            // copy() uses Minecraft's component-map copy-on-write contract.
            if (!ItemStack.areEqual(stack, values[i])) changed = true;
        }
        if (!changed) return;

        occupiedCount = 0;
        uniqueCount = 0;
        for (int i = 0; i < SLOT_COUNT; i++) {
            ItemStack stack = stacks[i];
            if (stack.isEmpty()) {
                values[i] = ItemStack.EMPTY;
                overlays[i] = false;
                staticOverlays[i] = false;
                names[i] = null;
                modelSlots[i] = -1;
                continue;
            }
            int leader = i;
            for (int previous = 0; previous < occupiedCount; previous++) {
                int candidate = occupiedSlots[previous];
                if (modelSlots[candidate] == candidate && ItemStack.areEqual(stack, stacks[candidate])) {
                    leader = candidate;
                    break;
                }
            }
            modelSlots[i] = leader;
            occupiedSlots[occupiedCount++] = i;
            if (leader == i) {
                if (names[i] == null || values[i].getItem() != stack.getItem()) {
                    names[i] = stack.getItem().getName().toString();
                }
                if (!ItemStack.areEqual(stack, values[i])) {
                    values[i] = stack.copy();
                    snapshotCopies++;
                }
                staticOverlays[i] = stack.getCount() != 1 || stack.isItemBarVisible();
                uniqueCount++;
            } else {
                values[i] = values[leader];
                staticOverlays[i] = staticOverlays[leader];
                names[i] = names[leader];
            }
        }
        revision++;
    }

    void refreshOverlays(ItemCooldownManager cooldowns) {
        for (int index = 0; index < occupiedCount; index++) {
            int slot = occupiedSlots[index];
            int leader = modelSlots[slot];
            overlays[slot] = leader == slot
                    ? staticOverlays[slot] || cooldowns != null && cooldowns.isCoolingDown(stacks[slot])
                    : overlays[leader];
        }
    }
}
