package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.api.system.font.msdf.MsdfFonts;
import vorga.phazeclient.api.system.shape.batched.BatchedRectangle;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.render.GuiMatrix;
import vorga.phazeclient.core.Main;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Rect;

import static vorga.phazeclient.implement.menu.components.AbstractComponent.INACTIVE_MOUSE;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.GAP;
import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.UNIT;

final class CosmeticLoadoutPanel {
    private final CosmeticViewState ui;
    private final CosmeticPainter paint;

    private final Animation actionHoverAnimation = new DecelerateAnimation()
            .setMs(170).setValue(1).setDirectionAndFinish(Direction.BACKWARDS);
    private final CosmeticPreviewItems previewItems = new CosmeticPreviewItems();
    private final CosmeticPlayerPreview playerPreview = new CosmeticPlayerPreview();

    CosmeticLoadoutPanel(CosmeticViewState ui, CosmeticPainter paint) {
        this.ui = ui;
        this.paint = paint;
    }

    void releasePlayerPreview() {
        playerPreview.releasePlayerPreview();
    }

    void renderPreview(DrawContext context, Layout layout, int mouseX, int mouseY) {
        Rect panel = layout.previewPanel();
        paint.fill(context, panel, MenuStyle.PANEL_SIDEBAR, UNIT);
        paint.fill(context, layout.outfit(), MenuStyle.PANEL_CHIP, UNIT);
        paint.centeredText(context, Lang.t("cosmetics.outfit"), 6.2F, layout.outfit(), MenuStyle.TEXT_MUTED);
        playerPreview.renderPreview(context, layout, ui, paint.alpha);
        paint.iconButton(context, layout.hideEquipped(), "visibility", ui.hideEquippedCosmetics ? "eye_slash" : "eye",
                ui.hideEquippedCosmetics, mouseX, mouseY);
        if (!CosmeticsState.NONE.equals(ui.previewSelection)) {
            paint.centeredText(context, Lang.t("cosmetics.previewing"), 4.8F,
                    new Rect(layout.name().x(), layout.name().y() - 12, layout.name().width(), 8), MenuStyle.TEXT_MUTED);
            String name = CosmeticsState.displayNameFor(ui.previewSelection);
            paint.drawCenteredWrappedText(context, name, 6.2F,
                    layout.name().x(), layout.name().y(), layout.name().width(), MenuStyle.TEXT_PRIMARY);
        }
        CosmeticsState state = CosmeticsState.getInstance();
        boolean equipped = state.isEquipped(ui.previewSelection);
        boolean selected = !CosmeticsState.NONE.equals(ui.previewSelection);
        boolean enabled = selected && (equipped || state.isAvailable(ui.previewSelection));
        Rect actionBounds = layout.action();
        boolean hovered = enabled && actionBounds.contains(mouseX, mouseY);
        actionHoverAnimation.setDirection(hovered ? Direction.FORWARDS : Direction.BACKWARDS);
        float hoverProgress = actionHoverAnimation.getOutputFloat();
        int buttonColor = !enabled ? MenuStyle.PANEL_SIDEBAR
                : equipped ? MenuStyle.PANEL_CHIP : 0xFF12351B;
        paint.fill(context, actionBounds, MenuStyle.mix(buttonColor, MenuStyle.TEXT_PRIMARY, hoverProgress * 0.07F), UNIT);
        String action = !selected ? Lang.t("cosmetics.select_to_preview")
                : Lang.t(!enabled ? "cosmetics.unavailable" : equipped ? "cosmetics.remove" : "cosmetics.equip");
        paint.centeredText(context, CosmeticPainter.fitText(MsdfFonts.medium(), action, selected ? 6.2F : 4.8F, actionBounds.width() - GAP),
                selected ? 6.2F : 4.8F, actionBounds,
                enabled && !equipped ? 0xFF00DF60 : MenuStyle.TEXT_MUTED);
        paint.tooltip(context, layout.hideEquipped(), Lang.t(ui.hideEquippedCosmetics
                ? "cosmetics.show_equipped" : "cosmetics.hide_equipped"), mouseX, mouseY);
    }

    void renderItemPicker(DrawContext context, Layout layout, int mouseX, int mouseY) {
        ui.itemPickerAnimation.setDirection(ui.itemPickerOpen ? Direction.FORWARDS : Direction.BACKWARDS);
        ui.materialPickerAnimation.setDirection(ui.materialPickerOpen && ui.itemPickerOpen ? Direction.FORWARDS : Direction.BACKWARDS);
        if (ui.selectedPreviewItem.isEmpty()) {
            paint.iconButton(context, layout.itemPicker(), "picker", "cross", ui.itemPickerOpen, mouseX, mouseY);
        } else {
            paint.iconButton(context, layout.itemPicker(), "picker", "item", ui.itemPickerOpen, mouseX, mouseY);
            CosmeticPreviewItems.draw(context, ui.selectedPreviewItem, layout.itemPicker(),
                    paint.hoverProgress("selected-item", layout.itemPicker().contains(mouseX, mouseY)), paint.alpha);
        }
        if (!ui.itemPickerOpen) paint.tooltip(context, layout.itemPicker(), ui.selectedPreviewItem.isEmpty()
                ? Lang.t("cosmetics.select_item") : ui.selectedPreviewItem.getName().getString(), mouseX, mouseY);
        float progress = ui.itemPickerAnimation.getOutputFloat();
        if (progress < 0.002F) return;
        renderPickerRail(context, layout, mouseX, mouseY, false, progress);
        float materialProgress = ui.materialPickerAnimation.getOutputFloat();
        if (materialProgress > 0.002F) renderPickerRail(context, layout, mouseX, mouseY, true, materialProgress);
    }

    private void renderPickerRail(DrawContext context, Layout layout, int mouseX, int mouseY,
                                  boolean materials, float progress) {
        Rect rail = materials ? layout.materialRail() : layout.itemRail();
        float horizontal = materials ? 1 : progress;
        float vertical = materials ? progress : 1;
        boolean overRail = ui.itemPickerOpen && (!materials || ui.materialPickerOpen)
                && rail.revealed(mouseX, mouseY, horizontal, vertical);
        int count = materials ? CosmeticPreviewItems.MATERIALS : CosmeticPreviewItems.TYPES;
        String key = materials ? "item-material:" : "item-type:";
        Rect hovered = null;
        ItemStack hoveredItem = ItemStack.EMPTY;
        BatchedRectangle.flushIfBatching();
        Main.getInstance().getScissorManager().push(GuiMatrix.mat4(context.getMatrices()),
                rail.x(), rail.y(), rail.width() * horizontal, rail.height() * vertical);
        try {
            paint.fill(context, rail, paint.buttonSurface(ui.itemPickerOpen, 0), 3);
            for (int i = 0; i < count; i++) {
                Rect slot = materials ? layout.materialRect(i) : layout.itemTypeRect(i);
                ItemStack icon = materials ? previewItems.icon(ui.selectedItemType, i) : previewItems.icon(i, ui.selectedMaterial);
                boolean hit = overRail && slot.contains(mouseX, mouseY);
                float hover = paint.hoverProgress(key + i, hit);
                if (hover > 0) paint.fill(context, slot, paint.buttonSurface(ui.itemPickerOpen, hover), 3);
                CosmeticPreviewItems.draw(context, icon, slot, hover, paint.alpha);
                if (hit && hovered == null) {
                    hovered = slot;
                    hoveredItem = icon;
                }
            }
            if (!materials) paint.iconButton(context, layout.itemClear(), "clear", "cross", ui.itemPickerOpen,
                    overRail ? mouseX : INACTIVE_MOUSE, mouseY);
        } finally {
            BatchedRectangle.flushIfBatching();
            Main.getInstance().getScissorManager().pop();
        }
        if (hovered != null) paint.tooltip(context, hovered, hoveredItem.getName().getString(), mouseX, mouseY);
        if (!materials && overRail) paint.tooltip(context, layout.itemClear(), Lang.t("cosmetics.clear_item"), mouseX, mouseY);
    }
}
