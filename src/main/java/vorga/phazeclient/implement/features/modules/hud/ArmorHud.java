package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;

public final class ArmorHud extends RectHudModule {
    private static final ArmorHud INSTANCE = new ArmorHud();

    public final BooleanSetting mainHand = new BooleanSetting("Main Hand", "Show the held item before armor").setValue(true);
    public final BooleanSetting offHand = new BooleanSetting("Off Hand", "Show the secondary item after armor").setValue(true);
    public final BooleanSetting itemOverlay = new BooleanSetting("Item Overlay", "Draw durability bars and cooldowns").setValue(true);
    public final BooleanSetting itemCount = new BooleanSetting("Item Count", "Count held items or ammunition across your inventory").setValue(true);
    public final BooleanSetting itemDamage = new BooleanSetting("Item Durability", "Show durability on both hands").setValue(true);
    public final BooleanSetting armorDamage = new BooleanSetting("Armor Durability", "Show durability on equipped armor").setValue(true);
    public final BooleanSetting hideUnbreakable = new BooleanSetting("Hide Unbreakable", "Hide durability on unbreakable items").setValue(true);
    public final BooleanSetting showProtection = new BooleanSetting("Protection", "Estimate damage reduction against a 10 point physical hit").setValue(false);
    public final BooleanSetting showToughness = new BooleanSetting("Armor Toughness", "Include toughness beside the protection estimate")
            .setValue(false).visible(showProtection::isValue);
    public final BooleanSetting horizontal = new BooleanSetting("Horizontal", "Arrange equipment in a row").setValue(false);
    public final BooleanSetting itemNames = new BooleanSetting("Item Names", "Include item names in the labels").setValue(false);
    public final SelectSetting labelPosition = new SelectSetting("Label Position", "Place labels relative to items")
            .value("Auto", "Right", "Left", "Top", "Bottom").selected("Auto");
    public final SelectSetting durabilityMode = new SelectSetting("Durability Mode", "How to display armor durability")
            .value("Units", "Percent", "None")
            .selected("Units");

    public final BooleanSetting showMaximum = new BooleanSetting("Show Maximum", "Show remaining and maximum durability")
            .setValue(false).visible(() -> "Units".equals(durabilityMode.getSelected()));
    public final BooleanSetting colorByDurability = new BooleanSetting(
            "Color By Durability",
            "Change the durability color at six remaining durability levels"
    ).setValue(false);

    public final SelectSetting thresholdMode = new SelectSetting("Thresholds", "Use percentage or remaining units for durability colors")
            .value("Percent", "Units").selected("Percent").visible(colorByDurability::isValue);
    public final ColorSetting highest = durabilityColor("Above 80", 0xFFFFFFFF);
    public final ColorSetting high = durabilityColor("61 to 80", 0xFF55FF55);
    public final ColorSetting medium = durabilityColor("41 to 60", 0xFFFFFF55);
    public final ColorSetting mediumLow = durabilityColor("26 to 40", 0xFFFFAA00);
    public final ColorSetting low = durabilityColor("11 to 25", 0xFFFF5555);
    public final ColorSetting lowest = durabilityColor("Up to 10", 0xFFAA0000);

    private ColorSetting durabilityColor(String range, int color) {
        return new ColorSetting(range, "Durability text color in this range").value(color).noAlpha()
                .visible(colorByDurability::isValue);
    }

    public static ArmorHud getInstance() {
        return INSTANCE;
    }

    private ArmorHud() {
        super("armor_hud", "Armor", ModuleCategory.HUD, 22, 60, 1, PanelStyle.EQUIPMENT);
        textColor.visible(() -> !colorByDurability.isValue());
        setup(mainSection, textShadow, showWhileTyping, background, border, borderThickness, borderColor,
                colorSection, backgroundPreset, customBackgroundColor, colorBrightness, backgroundOpacity,
                backgroundBlurRadius, cornerRounding,
                otherSection, mainHand, offHand, itemOverlay, itemCount, showProtection, showToughness,
                new SectionSetting("Layout"), horizontal, itemNames, labelPosition,
                new SectionSetting("Durability"), itemDamage, armorDamage, durabilityMode, showMaximum, hideUnbreakable,
                new SectionSetting("Durability Colors"), colorByDurability, textColor, thresholdMode,
                highest, high, medium, mediumLow, low, lowest);

        pair(textShadow, showWhileTyping);
        pair(background, border);
        pair(borderThickness, borderColor);
        pair(colorBrightness, backgroundOpacity);
        pair(backgroundBlurRadius, cornerRounding);
        pair(mainHand, offHand);
        pair(itemOverlay, itemCount);
        pair(showProtection, showToughness);
        pair(itemDamage, armorDamage);
        pair(showMaximum, hideUnbreakable);
        pair(colorByDurability, textColor);
        pair(highest, high);
        pair(medium, mediumLow);
        pair(low, lowest);
    }

    @Override
    public String getDescription() {
        return "Shows armor and durability on HUD";
    }

    @Override
    public String getIcon() {
        return "armor_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public String durabilityLabel(EquipmentSlot slot, ItemStack stack) {
        boolean hand = slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND;
        if (!(hand ? itemDamage : armorDamage).isValue()) return "";
        int maximum = stack.getMaxDamage();
        if (maximum <= 0 || hideUnbreakable.isValue() && !stack.isDamageable()) return "";
        return formatDurability(Math.max(0, maximum - stack.getDamage()), maximum);
    }

    public String formatDurability(int remaining, int max) {
        if ("Percent".equalsIgnoreCase(durabilityMode.getSelected())) {
            int percent = max <= 0 ? 0 : MathHelper.clamp((int) (100L * remaining / max), 0, 100);
            return percent + "%";
        }
        if ("None".equals(durabilityMode.getSelected())) return "";
        return showMaximum.isValue() ? remaining + "/" + max : String.valueOf(remaining);
    }

    public int colorForDurability(int remaining, int max) {
        if (!colorByDurability.isValue()) {
            return textColor.getColor();
        }
        if (max <= 0) {
            return textColor.getColor();
        }
        int level = thresholdMode.isSelected("Units") ? remaining : (int) (100L * remaining / max);
        if (level <= 10) return lowest.getColor();
        if (level <= 25) return low.getColor();
        if (level <= 40) return mediumLow.getColor();
        if (level <= 60) return medium.getColor();
        return (level <= 80 ? high : highest).getColor();
    }
}
