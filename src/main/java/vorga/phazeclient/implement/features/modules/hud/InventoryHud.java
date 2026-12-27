package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.render.item.KeyedItemRenderState;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import org.joml.Matrix3x2f;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class InventoryHud extends RectHudModule {
    private static final InventoryHud INSTANCE = new InventoryHud();

    public final BooleanSetting showEmpty = new BooleanSetting("Show Empty", "Keep the panel when storage is empty").setValue(true);
    public final BooleanSetting compact = new BooleanSetting("Compact Grid", "Use smaller margins around the inventory").setValue(true);
    public final BooleanSetting showGrid = new BooleanSetting("Slot Grid", "Mark individual slots").setValue(true)
            .visible(() -> background.isValue() && compact.isValue());
    public final ColorSetting gridColor = new ColorSetting("Grid Color", "Tint the slot interiors")
            .value(0x28FFFFFF).visible(() -> background.isValue() && compact.isValue() && showGrid.isValue());
    public final BooleanSetting tintPanel = new BooleanSetting("Tint Panel", "Tint the inventory texture with the background color")
            .setValue(false).visible(() -> background.isValue() && !compact.isValue());
    public final BooleanSetting drawCounts = new BooleanSetting(
            "Item Counts",
            "Draw the stack count badge on each item"
    ).setValue(true);

    private InventoryHud() {

        super("inventory_hud", "Inventory");

        backgroundPreset.setVisible(() -> background.isValue() && (compact.isValue() || tintPanel.isValue()));
        colorBrightness.setVisible(() -> background.isValue() && (compact.isValue() || tintPanel.isValue())
                && !isVanillaPreset() && !isCustomColorPreset());
        backgroundOpacity.setVisible(() -> background.isValue() && (compact.isValue() || tintPanel.isValue()) && !isVanillaPreset());
        customBackgroundColor.setVisible(() -> background.isValue() && (compact.isValue() || tintPanel.isValue()) && isCustomColorPreset());
        backgroundBlurRadius.setVisible(() -> false);
        textShadow.setVisible(drawCounts::isValue);
        textColor.setVisible(drawCounts::isValue);
        showBrackets.setVisible(() -> false);
        removeSetting(cornerRounding);
        setup(new SectionSetting("Inventory"), showEmpty, drawCounts,
                new SectionSetting("Grid"), compact, tintPanel, showGrid, gridColor);
        pair(compact, tintPanel);
        pair(showGrid, gridColor);
    }

    public static InventoryHud getInstance() {
        return INSTANCE;
    }

    private static final class ItemSnapshots {
        private static final InventoryHudItems ITEMS = new InventoryHudItems();
    }
    private static long itemRenderPasses;
    private static long submittedItems;
    private static long resolvedItemModels;
    private static int lastSubmittedItems;
    private static int lastResolvedItemModels;
    private static int itemOverflow;

    public static void refreshSnapshotIfStale(MinecraftClient mc) {
        var player = mc == null ? null : mc.player;
        InventoryHudItems items = ItemSnapshots.ITEMS;
        items.refresh(player == null ? null : player.getInventory().getMainStacks());
        items.refreshOverlays(player == null ? null : player.getItemCooldownManager());
    }

    public boolean visible(MinecraftClient client, boolean editing) {
        if (editing || showEmpty.isValue()) return true;
        var stacks = client.player.getInventory().getMainStacks();
        int end = Math.min(stacks.size(), InventoryHudItems.FIRST_SLOT + InventoryHudItems.SLOT_COUNT);
        for (int i = InventoryHudItems.FIRST_SLOT; i < end; i++) {
            if (!stacks.get(i).isEmpty()) return true;
        }
        return false;
    }

    public static ItemStack[] getSnapshotStacks() {
        return ItemSnapshots.ITEMS.stacks;
    }

    public static boolean[] getSnapshotOverlayFlags() {
        return ItemSnapshots.ITEMS.overlays;
    }

    public void renderItems(DrawContext context, MinecraftClient client, int slotOffset, int slotStep,
                            boolean drawCounts) {
        lastSubmittedItems = 0;
        lastResolvedItemModels = 0;
        itemOverflow = 0;
        refreshSnapshotIfStale(client);
        if (context == null || client == null || client.player == null) return;
        InventoryHudItems items = ItemSnapshots.ITEMS;
        itemRenderPasses++;
        if (items.occupiedCount == 0) return;

        // Models and the copied pose belong to this GUI queue. Animated items must resolve
        // afresh on subsequent passes even when all component snapshots still match.
        KeyedItemRenderState[] models = items.uniqueCount == items.occupiedCount
                ? null : new KeyedItemRenderState[items.uniqueCount];
        var manager = client.getItemModelManager();
        var scissor = context.scissorStack.peekLast();
        int color = drawCounts ? textColor.getColor() : 0;
        boolean shadow = drawCounts && textShadow.isValue();
        boolean nativeCounts = color == 0xFFFFFFFF && shadow;
        Matrix3x2f pose = new Matrix3x2f(context.getMatrices());
        for (int index = 0; index < items.occupiedCount; index++) {
            int slot = items.occupiedSlots[index];
            ItemStack stack = items.stacks[slot];
            KeyedItemRenderState model;
            if (items.modelSlots[slot] == slot) {
                model = new KeyedItemRenderState();
                manager.clearAndUpdate(model, stack, ItemDisplayContext.GUI, client.world, client.player, 0);
                if (models != null) models[items.modelIndices[slot]] = model;
                resolvedItemModels++;
                lastResolvedItemModels++;
            } else model = models[items.modelIndices[slot]];
            int x = slotOffset + slot % 9 * slotStep;
            int y = slotOffset + slot / 9 * slotStep;
            var item = new ItemGuiElementRenderState(items.names[slot], pose, model, x, y, scissor);
            // Vanilla computes these unscaled bounds for oversized resource-pack models.
            // Reuse them so partial HUD blits preserve pixels outside a normal 16x16 slot.
            var bounds = item.oversizedBounds();
            if (bounds != null) {
                int horizontal = Math.max(x - bounds.getLeft(), bounds.getRight() - x - 16);
                int vertical = Math.max(y - bounds.getTop(), bounds.getBottom() - y - 16);
                itemOverflow = Math.max(itemOverflow, Math.max(horizontal, vertical));
            }
            context.state.addItem(item);
            submittedItems++;
            lastSubmittedItems++;
            if (drawCounts && items.overlays[slot]) {
                String count = items.counts[slot];
                boolean custom = count != null && !nativeCounts;
                context.drawStackOverlay(client.textRenderer, stack, x, y, custom ? "" : count);
                if (custom) {
                    int width = client.textRenderer.getWidth(count);
                    itemOverflow = Math.max(itemOverflow, width - 17);
                    context.drawText(client.textRenderer, count, x + 17 - width, y + 9, color, shadow);
                }
            }
        }
    }

    public static long getItemRenderPasses() { return itemRenderPasses; }
    public static long getSubmittedItems() { return submittedItems; }
    public static long getResolvedItemModels() { return resolvedItemModels; }
    public static int getLastSubmittedItems() { return lastSubmittedItems; }
    public static int getLastResolvedItemModels() { return lastResolvedItemModels; }
    public static int getItemOverflow() { return itemOverflow; }
    public static long getInventoryContentRevision() { return ItemSnapshots.ITEMS.revision; }
    public static long getInventorySnapshotCopies() { return ItemSnapshots.ITEMS.snapshotCopies; }

    @Override
    public String getDescription() {
        return "Shows your 27 inventory storage slots on the HUD";
    }

    @Override
    public String getIcon() {
        return "inventory_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

}
