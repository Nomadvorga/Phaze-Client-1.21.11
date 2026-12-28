package vorga.phazeclient.base.util;

import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import vorga.phazeclient.api.system.localization.LocalizationManager;

/** Client localization facade, independent of Minecraft's selected locale. */
public final class Lang {
    public static final String EN = LocalizationManager.ENGLISH;
    public static final String RU = LocalizationManager.RUSSIAN;
    private static final LocalizationManager STRINGS = LocalizationManager.getInstance();

    private Lang() {}

    public static void setActive(String locale) {
        STRINGS.setActive(locale);
    }

    public static String getActive() {
        return STRINGS.getActive();
    }

    public static Text itemName(ItemStack stack) {
        return ItemNameLocalization.getName(stack, RU.equals(getActive()));
    }

    public static String t(String key) {
        return STRINGS.get(key);
    }

    public static String count(String key, long number) {
        return STRINGS.count(key, number);
    }
}
