package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.render.state.ItemGuiElementRenderState;
import net.minecraft.client.render.item.KeyedItemRenderState;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import org.joml.Matrix3x2f;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;

public final class InventoryHud extends RectHudModule {
    private static final InventoryHud INSTANCE = new InventoryHud();

    public final BooleanSetting drawCounts = new BooleanSetting(
            "Item Counts",
            "Draw the stack count badge on each item"
    ).setValue(true);

    private InventoryHud() {

        super("inventory_hud", "Inventory");

        background.setVisible(() -> false);
        backgroundPreset.setVisible(() -> false);
        colorBrightness.setVisible(() -> false);
        backgroundOpacity.setVisible(() -> false);
        backgroundBlurRadius.setVisible(() -> false);
        textShadow.setVisible(() -> false);
        showBrackets.setVisible(() -> false);

        mainSection.setVisible(() -> false);
        colorSection.setVisible(() -> false);
        settings().remove(otherSection);
        settings().remove(cornerRounding);

        drawCounts.setFullWidth(true);
        setup(drawCounts);
    }

    public static InventoryHud getInstance() {
        return INSTANCE;
    }

    // Module discovery also runs before Minecraft's registries are bootstrapped.
    // Construct ItemStack-backed snapshots only on the first actual inventory use.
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

    public static ItemStack[] getSnapshotStacks() {
        return ItemSnapshots.ITEMS.stacks;
    }

    public static boolean[] getSnapshotOverlayFlags() {
        return ItemSnapshots.ITEMS.overlays;
    }

    /** Called inside the existing inventory-panel transform, before its normal GUI flush. */
    public void renderItems(DrawContext context, MinecraftClient client, int slotOffset, int slotStep,
                            boolean drawCounts) {
        lastSubmittedItems = 0;
        lastResolvedItemModels = 0;
        refreshSnapshotIfStale(client);
        if (context == null || client == null || client.player == null) return;
        InventoryHudItems ITEMS = ItemSnapshots.ITEMS;
        itemRenderPasses++;
        if (ITEMS.occupiedCount == 0) return;

        // The deferred GUI queue owns these states after addItem. Never clear or
        // update them again, including later HUD captures in the same game tick.
        // Fresh resolution also observes model reloads and animated predicates.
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
                context.drawStackOverlay(client.textRenderer, stack, x, y);
            }
        }
    }

    // Render-thread counters: successful queue submissions, not screen/readback estimates.
    public static long getItemRenderPasses() { return itemRenderPasses; }
    public static long getSubmittedItems() { return submittedItems; }
    public static long getResolvedItemModels() { return resolvedItemModels; }
    public static int getLastSubmittedItems() { return lastSubmittedItems; }
    public static int getLastResolvedItemModels() { return lastResolvedItemModels; }
    public static long getInventoryContentRevision() { return ItemSnapshots.ITEMS.revision; }
    public static long getInventorySnapshotCopies() { return ItemSnapshots.ITEMS.snapshotCopies; }

    @Override
    public String getDescription() {
        return "Renders your 27 storage slots or last-seen ender chest on the HUD";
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
