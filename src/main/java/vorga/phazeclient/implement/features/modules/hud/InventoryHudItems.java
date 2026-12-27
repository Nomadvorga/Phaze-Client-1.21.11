package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.player.ItemCooldownManager;
import net.minecraft.item.ItemStack;

import java.util.Arrays;
import java.util.List;

final class InventoryHudItems {
    static final int FIRST_SLOT = 9;
    static final int SLOT_COUNT = 27;

    final ItemStack[] stacks = new ItemStack[SLOT_COUNT];
    final boolean[] overlays = new boolean[SLOT_COUNT];
    final String[] names = new String[SLOT_COUNT];
    final String[] counts = new String[SLOT_COUNT];
    final int[] modelSlots = new int[SLOT_COUNT];
    final int[] modelIndices = new int[SLOT_COUNT];
    final int[] occupiedSlots = new int[SLOT_COUNT];
    private final ItemStack[] values = new ItemStack[SLOT_COUNT];
    private final int[] leaders = new int[SLOT_COUNT];
    // The 27 storage slots fit in one mask. Only groups without a count or item bar
    // need a separate cooldown query to decide whether an overlay is visible.
    private final int[] groupMembers = new int[SLOT_COUNT];
    private int cooldownLeaders;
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
        int changed = 0;
        int limit = mainStacks == null ? 0 : mainStacks.size();
        for (int i = 0; i < SLOT_COUNT; i++) {
            int slot = FIRST_SLOT + i;
            ItemStack stack = slot < limit ? mainStacks.get(slot) : ItemStack.EMPTY;
            if (stack == null || stack.isEmpty()) stack = ItemStack.EMPTY;
            stacks[i] = stack;
            if (stack != values[i] && !ItemStack.areEqual(stack, values[i])) changed |= 1 << i;
        }
        if (changed == 0) return;

        occupiedCount = 0;
        uniqueCount = 0;
        cooldownLeaders = 0;
        for (int i = 0; i < SLOT_COUNT; i++) {
            ItemStack stack = stacks[i];
            int bit = 1 << i;
            if (stack == ItemStack.EMPTY) {
                values[i] = ItemStack.EMPTY;
                overlays[i] = false;
                names[i] = null;
                counts[i] = null;
                modelSlots[i] = -1;
                continue;
            }
            int leader = i;
            for (int previous = 0; previous < uniqueCount; previous++) {
                int candidate = leaders[previous];
                // Unchanged slots already share one immutable snapshot per exact value.
                boolean same = (changed & (bit | 1 << candidate)) == 0
                        ? values[i] == values[candidate] : ItemStack.areEqual(stack, stacks[candidate]);
                if (same) {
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
                if ((changed & bit) != 0) {
                    int count = stack.getCount();
                    if (count != values[i].getCount()) counts[i] = count == 1 ? null : Integer.toString(count);
                    values[i] = stack.copy();
                    snapshotCopies++;
                }
                overlays[i] = counts[i] != null || stack.isItemBarVisible();
                if (!overlays[i]) cooldownLeaders |= bit;
                groupMembers[i] = bit;
                modelIndices[i] = uniqueCount;
                leaders[uniqueCount++] = i;
            } else {
                values[i] = values[leader];
                overlays[i] = overlays[leader];
                names[i] = names[leader];
                counts[i] = counts[leader];
                groupMembers[leader] |= bit;
                modelIndices[i] = modelIndices[leader];
            }
        }
        revision++;
    }

    void refreshOverlays(ItemCooldownManager cooldowns) {
        for (int pending = cooldownLeaders; pending != 0; pending &= pending - 1) {
            int leader = Integer.numberOfTrailingZeros(pending);
            boolean visible = cooldowns != null && cooldowns.isCoolingDown(stacks[leader]);
            if (visible == overlays[leader]) continue;
            for (int members = groupMembers[leader]; members != 0; members &= members - 1) {
                overlays[Integer.numberOfTrailingZeros(members)] = visible;
            }
        }
    }
}
