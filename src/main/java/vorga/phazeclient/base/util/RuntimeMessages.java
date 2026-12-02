package vorga.phazeclient.base.util;

import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

/** Localized message bodies; PhazeAnnouncements retains sole ownership of the branded prefix. */
public final class RuntimeMessages {
    private RuntimeMessages() { }

    public static MutableText armor(ClientItemNames.Name name, EquipmentSlot slot, boolean broken) {
        String agreement = armorAgreement(name, slot);
        Text item = name != null ? name.text() : Text.literal(Lang.t(switch (slot) {
            case HEAD -> "alert.armor.helmet";
            case CHEST -> "alert.armor.chestplate";
            case LEGS -> "alert.armor.leggings";
            case FEET -> "alert.armor.boots";
            default -> "alert.armor.generic";
        }));
        return Text.empty().formatted(broken ? Formatting.RED : Formatting.WHITE)
                .append(item)
                .append(Text.literal(Lang.t("alert.armor." + (broken ? "broken" : "low") + agreement)));
    }

    public static MutableText pickaxeLow(ItemStack stack, int remaining) {
        return Text.empty().formatted(Formatting.RED)
                .append(ClientItemNames.displayName(stack))
                .append(Text.literal(Lang.t("alert.pickaxe.low")))
                .append(Text.literal(Lang.t("alert.pickaxe.remaining").replace("%d", Integer.toString(remaining)))
                        .formatted(Formatting.GOLD));
    }

    private static String armorAgreement(ClientItemNames.Name name, EquipmentSlot slot) {
        if (slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET || name != null && name.isOf(Items.ELYTRA)) {
            return "_plural";
        }
        if (name != null && (name.isOf(Items.LEATHER_CHESTPLATE) || name.isOf(Items.CHAINMAIL_CHESTPLATE))
                || slot != EquipmentSlot.HEAD && slot != EquipmentSlot.CHEST) {
            return "_feminine";
        }
        return "";
    }

    public static MutableText pickup(ClientItemNames.Name name, int amount) {
        return Text.literal(Lang.t("alert.pickup")).formatted(Formatting.GRAY)
                .append(name.text())
                .append(Text.literal(" x" + amount).formatted(Formatting.GRAY));
    }
}
