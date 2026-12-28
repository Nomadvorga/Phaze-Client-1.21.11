package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticLayout.Layout;

import static vorga.phazeclient.implement.menu.components.implement.other.CosmeticViewState.CATEGORIES;

/** Hit testing follows drawing order. An open sort menu consumes the whole click. */
final class CosmeticInput {
    private final CosmeticViewState ui;
    private final Runnable clickSound;
    private boolean rotating;
    private double dragX;
    private double dragY;

    CosmeticInput(CosmeticViewState ui, Runnable clickSound) {
        this.ui = ui;
        this.clickSound = clickSound;
    }

    boolean click(Layout layout, double x, double y) {
        if (ui.sortOpen) {
            ui.sortOpen = false;
            for (int i = 0; i < 2; i++) {
                if (layout.sortOption(i).contains(x, y)) {
                    ui.sortDescending = i == 1;
                    ui.scroll.reset();
                    break;
                }
            }
            return true;
        }
        if (layout.sort().contains(x, y)) {
            ui.sortOpen = true;
            ui.search.focus(false);
            return true;
        }
        ui.search.focus(layout.search().contains(x, y));
        if (ui.search.focused() || pickerClick(layout, x, y)) return true;
        if (layout.hideEquipped().contains(x, y)) {
            ui.hideEquippedCosmetics = !ui.hideEquippedCosmetics;
            return true;
        }
        ui.closePicker();
        if (layout.catalogScrollTrack().contains(x, y)
                && ui.scroll.grab(layout, x, y, layout.catalogMaxScroll(ui.items().size()))) return true;
        for (int i = 0; i < CATEGORIES.size(); i++) {
            if (layout.categoryRect(i).contains(x, y)) {
                ui.category = CATEGORIES.get(i);
                ui.scroll.reset();
                clickSound.run();
                return true;
            }
        }
        if (layout.catalog().contains(x, y)) {
            var items = ui.items();
            int hit = layout.cardAt(x, y, ui.scroll.offset(), items.size());
            if (hit < 0) return false;
            String id = items.get(hit).id();
            if (CosmeticsState.getInstance().isAvailable(id)) {
                ui.previewSelection = id.equals(ui.previewSelection) ? CosmeticsState.NONE : id;
                rotating = false;
                clickSound.run();
            }
            return true;
        }
        if (layout.playerViewport().contains(x, y)) {
            rotating = true;
            dragX = x;
            dragY = y;
            return true;
        }
        if (!layout.action().contains(x, y)) return false;
        toggleEquipped();
        return true;
    }

    private boolean pickerClick(Layout layout, double x, double y) {
        if (layout.itemPicker().contains(x, y)) {
            if (ui.itemPickerOpen) ui.closePicker();
            else ui.itemPickerOpen = true;
            return true;
        }
        if (!ui.itemPickerOpen) return false;
        if (ui.materialPickerOpen && layout.materialRail().contains(x, y)) {
            if (!layout.materialRail().revealed(x, y, 1, ui.materialPickerAnimation.getOutputFloat())) return true;
            for (int i = 0; i < CosmeticPreviewItems.MATERIALS; i++) {
                if (layout.materialRect(i).contains(x, y)) {
                    ui.selectedMaterial = i;
                    ui.selectedPreviewItem = CosmeticPreviewItems.selection(ui.selectedItemType, i);
                    return true;
                }
            }
        }
        if (!layout.itemRail().contains(x, y)) return false;
        if (!layout.itemRail().revealed(x, y, ui.itemPickerAnimation.getOutputFloat(), 1)) return true;
        for (int i = 0; i < CosmeticPreviewItems.TYPES; i++) {
            if (layout.itemTypeRect(i).contains(x, y)) {
                ui.selectedItemType = i;
                ui.selectedPreviewItem = CosmeticPreviewItems.selection(i, ui.selectedMaterial);
                ui.materialPickerOpen = true;
                return true;
            }
        }
        if (layout.itemClear().contains(x, y)) {
            ui.selectedPreviewItem = ItemStack.EMPTY;
            ui.closePicker();
        }
        return true;
    }

    private void toggleEquipped() {
        String selection = ui.previewSelection;
        if (CosmeticsState.NONE.equals(selection)) return;
        CosmeticsState state = CosmeticsState.getInstance();
        boolean equipped = state.isEquipped(selection);
        if (!equipped) {
            if (!state.isAvailable(selection)) return;
            state.setSelected(selection);
        }
        state.setEquipped(selection, !equipped);
        clickSound.run();
    }

    boolean dragging() {
        return rotating || ui.scroll.dragging();
    }

    boolean drag(Layout layout, double x, double y) {
        if (rotating) {
            ui.previewYaw = (ui.previewYaw - (float) (x - dragX) * 2.2F) % 360.0F;
            ui.previewPitch = (ui.previewPitch - (float) (y - dragY) * 2.2F) % 360.0F;
            dragX = x;
            dragY = y;
            return true;
        }
        if (!ui.scroll.dragging()) return false;
        ui.scroll.drag(layout, y, layout.catalogMaxScroll(ui.items().size()));
        return true;
    }

    boolean release() {
        boolean consumed = dragging();
        rotating = false;
        ui.scroll.release();
        return consumed;
    }

    boolean scroll(Layout layout, double x, double y, double amount) {
        if (!layout.catalog().contains(x, y)) return false;
        return ui.sortOpen || ui.scroll.wheel(amount, layout.catalogMaxScroll(ui.items().size()));
    }

    boolean key(int key, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) return ui.dismiss();
        boolean control = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0;
        if (control && key == GLFW.GLFW_KEY_F) {
            ui.sortOpen = false;
            if (!ui.search.focused()) ui.search.focus(true);
            return true;
        }
        return ui.search.key(key, control, () -> MinecraftClient.getInstance().keyboard.getClipboard(),
                text -> MinecraftClient.getInstance().keyboard.setClipboard(text));
    }
}
