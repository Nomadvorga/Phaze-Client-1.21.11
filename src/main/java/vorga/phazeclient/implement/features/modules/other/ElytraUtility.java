package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.EquippableComponent;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.base.util.PhazeAnnouncements;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.ServerUtil;

/** Manual hotbar selection only; this module never equips or moves armor. */
public final class ElytraUtility extends Module {
    private static final ElytraUtility INSTANCE = new ElytraUtility();
    private static final int HOTBAR_SIZE = 9;

    public final SectionSetting generalSection = new SectionSetting("General");
    public final BindSetting keybind = new BindSetting("Keybind", "Key to select elytra/chestplate in the hotbar")
            .setKey(GLFW.GLFW_KEY_R);

    private ElytraUtility() {
        super("elytrautility", "Elytra Swap", ModuleCategory.UTILITIES);
        keybind.setFullWidth(true);
        setup(generalSection, keybind);
    }

    public static ElytraUtility getInstance() { return INSTANCE; }
    @Override public String getDescription() {
        return "Select elytra or a chestplate in the hotbar on key press; does not equip items";
    }
    @Override public String getIcon() { return "elytrautility.png"; }
    @Override public float getIconSize() { return 21.0F; }
    @Override public boolean isCanBind() { return false; }
    @Override public boolean isServerAllowed() { return ServerUtil.isElytraUtilitySupported(); }

    public void onBindStateChanged(int code, int action) {
        if (!isEnabled() || action != GLFW.GLFW_PRESS || keybind.getKey() == GLFW.GLFW_KEY_UNKNOWN
                || code != keybind.getKey() || !isServerAllowed()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null || mc.currentScreen != null) return;
        int selected = mc.player.getInventory().getSelectedSlot();
        ItemStack held = mc.player.getInventory().getStack(selected);
        boolean wantElytra = !held.isOf(Items.ELYTRA);
        int target = findHotbarSlot(mc, selected, wantElytra);
        if (target < 0 && !held.isOf(Items.ELYTRA) && !isChestplate(held)) {
            target = findHotbarSlot(mc, selected, false);
        }
        if (target >= 0) {
            mc.player.getInventory().setSelectedSlot(target);
        } else {
            mc.player.sendMessage(PhazeAnnouncements.systemMessage(
                    Text.literal(Lang.t("alert.required_hotbar_item"))), true);
        }
    }

    private static int findHotbarSlot(MinecraftClient mc, int selected, boolean elytra) {
        for (int offset = 1; offset < HOTBAR_SIZE; offset++) {
            int slot = (selected + offset) % HOTBAR_SIZE;
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (elytra ? stack.isOf(Items.ELYTRA) : isChestplate(stack)) return slot;
        }
        return -1;
    }

    private static boolean isChestplate(ItemStack stack) {
        if (stack.isEmpty() || stack.isOf(Items.ELYTRA)) return false;
        EquippableComponent component = stack.get(DataComponentTypes.EQUIPPABLE);
        return component != null && component.slot() == EquipmentSlot.CHEST;
    }
}
