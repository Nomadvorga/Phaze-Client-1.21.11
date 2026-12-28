package vorga.phazeclient.implement.menu.components.implement.other;

import net.minecraft.item.ItemStack;
import vorga.phazeclient.api.system.animation.Animation;
import vorga.phazeclient.api.system.animation.Direction;
import vorga.phazeclient.api.system.animation.implement.DecelerateAnimation;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.implement.cosmetics.CosmeticsState;
import vorga.phazeclient.implement.menu.components.implement.other.CosmeticCatalogIndex.CatalogItem;

import java.util.List;

/** One locker session. Catalog preferences and the held item survive closing the page. */
final class CosmeticViewState {
    static final List<String> CATEGORIES = List.of("ALL", "WINGS", "HALOS", "BACK_WINGS", "PETS", "TAILS",
            "GLOVES", "HATS", "TRAILS", "ACCESSORIES", "HAND_EFFECTS", "BOOTS", "AURAS", "JACKETS");
    private static final float DEFAULT_PREVIEW_YAW = -35.0F;
    private static final float DEFAULT_PREVIEW_PITCH = 18.0F;

    private final CosmeticCatalogIndex index = new CosmeticCatalogIndex();
    final CosmeticCatalogScroll scroll = new CosmeticCatalogScroll();
    final CosmeticSearch search = new CosmeticSearch(scroll::reset);
    String category = "ALL";
    boolean sortDescending;
    boolean sortOpen;
    boolean open;
    String previewSelection = CosmeticsState.NONE;
    float previewYaw = DEFAULT_PREVIEW_YAW;
    float previewPitch = DEFAULT_PREVIEW_PITCH;
    boolean hideEquippedCosmetics;
    boolean itemPickerOpen;
    boolean materialPickerOpen;
    int selectedItemType;
    int selectedMaterial = 4;
    ItemStack selectedPreviewItem = ItemStack.EMPTY;
    final Animation itemPickerAnimation = pickerAnimation();
    final Animation materialPickerAnimation = pickerAnimation();

    private static Animation pickerAnimation() {
        return new DecelerateAnimation().setMs(140).setValue(1).setDirectionAndFinish(Direction.BACKWARDS);
    }

    void begin() {
        open = true;
        dismiss();
        scroll.reset();
        previewSelection = CosmeticsState.NONE;
        previewYaw = DEFAULT_PREVIEW_YAW;
        previewPitch = DEFAULT_PREVIEW_PITCH;
    }

    void close() {
        open = false;
        dismiss();
        scroll.release();
        itemPickerAnimation.setDirectionAndFinish(Direction.BACKWARDS);
        materialPickerAnimation.setDirectionAndFinish(Direction.BACKWARDS);
    }

    boolean dismiss() {
        boolean consumed = sortOpen || itemPickerOpen || search.focused();
        sortOpen = false;
        closePicker();
        search.focus(false);
        return consumed;
    }

    void closePicker() {
        itemPickerOpen = false;
        materialPickerOpen = false;
    }

    CosmeticCatalogIndex catalogIndex() {
        index.refresh(CosmeticsState.getInstance().getCatalog(), Lang.getActive());
        return index;
    }

    List<CatalogItem> items() {
        return catalogIndex().items(category, search.query(), sortDescending);
    }
}
