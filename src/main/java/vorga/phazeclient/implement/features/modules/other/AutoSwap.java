package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BindSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.base.util.PhazeAnnouncements;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.ServerUtil;

import java.util.Locale;

/** Manually selects an existing hotbar item; never transfers or uses items. */
public final class AutoSwap extends Module {
    private static final AutoSwap INSTANCE = new AutoSwap();
    private static final int HOTBAR_SIZE = 9;

    public final SectionSetting generalSection = new SectionSetting("General");
    public final BindSetting keybind = new BindSetting("Keybind", "Key to select an item in the hotbar");
    public final SelectSetting swapType = new SelectSetting("Swap Type", "Item pair to select in the hotbar")
            .value("Sphere -> Totem", "Sphere -> Talisman", "Talisman -> Totem", "Talisman -> Talisman", "Sphere -> Sphere")
            .selected("Sphere -> Totem");

    private AutoSwap() {
        // Keep the id and saved setting names compatible with existing configs.
        super("autoswap", "Auto Swap", ModuleCategory.UTILITIES);
        keybind.setFullWidth(true);
        swapType.setFullWidth(true);
        setup(generalSection, keybind, swapType);
    }

    public static AutoSwap getInstance() { return INSTANCE; }

    @Override public String getDescription() {
        return "Select paired items in the hotbar on key press, without moving or using them";
    }

    @Override public String getIcon() { return "autoswap.png"; }
    @Override public float getIconSize() { return 21.0F; }
    @Override public boolean isCanBind() { return false; }
    @Override public boolean isServerAllowed() { return ServerUtil.isAutoSwapSupported(); }

    /** Called by the keyboard handler only for a manual key press. */
    public void activateDirectSwap() {
        if (!isEnabled() || !canActivateInGame() || !isServerAllowed()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        int selected = mc.player.getInventory().getSelectedSlot();
        Kind current = kindOf(mc.player.getInventory().getStack(selected));
        String[] pair = swapType.getSelected().split(" -> ", 2);
        Kind first = Kind.fromSetting(pair[0]);
        Kind second = pair.length == 2 ? Kind.fromSetting(pair[1]) : first;
        if (first == Kind.OTHER || second == Kind.OTHER) return;
        Kind wanted = current == first ? second : first;
        int target = findHotbarSlot(mc, selected, wanted);
        if (target < 0 && current != first && current != second) {
            target = findHotbarSlot(mc, selected, second);
        }
        if (target >= 0) {
            // Vanilla synchronizes the selected hotbar slot. Inventory contents stay unchanged.
            mc.player.getInventory().setSelectedSlot(target);
        } else {
            mc.player.sendMessage(PhazeAnnouncements.systemMessage(
                    Text.literal(Lang.t("alert.required_hotbar_item"))), true);
        }
    }

    public boolean canActivateInGame() {
        MinecraftClient mc = MinecraftClient.getInstance();
        return mc != null && mc.player != null && mc.world != null && mc.currentScreen == null;
    }

    private static int findHotbarSlot(MinecraftClient mc, int selected, Kind wanted) {
        for (int offset = 1; offset < HOTBAR_SIZE; offset++) {
            int slot = (selected + offset) % HOTBAR_SIZE;
            if (kindOf(mc.player.getInventory().getStack(slot)) == wanted) return slot;
        }
        return -1;
    }

    private static Kind kindOf(ItemStack stack) {
        if (stack.isEmpty()) return Kind.OTHER;
        if (stack.isOf(Items.TOTEM_OF_UNDYING)) return Kind.TOTEM;
        String name = stack.getName().getString().toLowerCase(Locale.ROOT);
        if (name.contains("сфера")) return Kind.SPHERE;
        if (name.contains("талисман")) return Kind.TALISMAN;
        if (name.contains("тотем")) return Kind.TOTEM;
        return Kind.OTHER;
    }

    private enum Kind {
        SPHERE, TALISMAN, TOTEM, OTHER;

        static Kind fromSetting(String value) {
            return switch (value) {
                case "Sphere" -> SPHERE;
                case "Talisman" -> TALISMAN;
                case "Totem" -> TOTEM;
                default -> OTHER;
            };
        }
    }
}
