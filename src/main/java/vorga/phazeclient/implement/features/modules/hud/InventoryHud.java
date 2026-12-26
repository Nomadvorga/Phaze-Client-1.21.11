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
        settings().remove(cornerRounding);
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

    public static void refreshSnapshotIfStale(MinecraftClient mc) {
        InventoryHudItems ITEMS = ItemSnapshots.ITEMS;
        ITEMS.refresh(mc != null && mc.player != null ? mc.player.getInventory().getMainStacks() : null);
        ITEMS.refreshOverlays(mc != null && mc.player != null ? mc.player.getItemCooldownManager() : null);
    }

    public boolean visible(MinecraftClient client, boolean editing) {
        if (editing || showEmpty.isValue()) return true;
        var stacks = client.player.getInventory().getMainStacks();
        for (int i = InventoryHudItems.FIRST_SLOT; i < stacks.size(); i++) {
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
        refreshSnapshotIfStale(client);
        if (context == null || client == null || client.player == null) return;
        InventoryHudItems ITEMS = ItemSnapshots.ITEMS;
        itemRenderPasses++;
        if (ITEMS.occupiedCount == 0) return;

        KeyedItemRenderState[] models = new KeyedItemRenderState[InventoryHudItems.SLOT_COUNT];
        Matrix3x2f pose = new Matrix3x2f(context.getMatrices());
        for (int index = 0; index < ITEMS.occupiedCount; index++) {
            int slot = ITEMS.occupiedSlots[index];
            int leader = ITEMS.modelSlots[slot];
            ItemStack stack = ITEMS.stacks[slot];
            KeyedItemRenderState model = models[leader];
            if (model == null) {
                model = new KeyedItemRenderState();
                client.getItemModelManager().clearAndUpdate(model, stack, ItemDisplayContext.GUI,
                        client.world, client.player, 0);
                models[leader] = model;
                resolvedItemModels++;
                lastResolvedItemModels++;
            }
            int x = slotOffset + slot % 9 * slotStep;
            int y = slotOffset + slot / 9 * slotStep;
            context.state.addItem(new ItemGuiElementRenderState(ITEMS.names[slot], pose,
                    model, x, y, context.scissorStack.peekLast()));
            submittedItems++;
            lastSubmittedItems++;
            if (drawCounts && ITEMS.overlays[slot]) {
                if (stack.getCount() == 1 || textColor.getColor() == 0xFFFFFFFF && textShadow.isValue()) {
                    context.drawStackOverlay(client.textRenderer, stack, x, y);
                } else {
                    drawColoredCount(context, client, stack, x, y);
                }
            }
        }
    }

    private void drawColoredCount(DrawContext context, MinecraftClient client, ItemStack stack, int x, int y) {
        context.drawStackOverlay(client.textRenderer, stack, x, y, "");
        String count = Integer.toString(stack.getCount());
        context.drawText(client.textRenderer, count, x + 17 - client.textRenderer.getWidth(count), y + 9,
                textColor.getColor(), textShadow.isValue());
    }

    public static long getItemRenderPasses() { return itemRenderPasses; }
    public static long getSubmittedItems() { return submittedItems; }
    public static long getResolvedItemModels() { return resolvedItemModels; }
    public static int getLastSubmittedItems() { return lastSubmittedItems; }
    public static int getLastResolvedItemModels() { return lastResolvedItemModels; }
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
