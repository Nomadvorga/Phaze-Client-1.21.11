package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.system.hud.HudBuffer;
import vorga.phazeclient.api.system.hud.HudScaleLimits;
import vorga.phazeclient.implement.menu.MenuPalettes;

public final class ArmorHud extends Module {
    private static final ArmorHud INSTANCE = new ArmorHud();
    private static final float DEFAULT_HUD_X = 22.0f;
    private static final float DEFAULT_HUD_Y = 60.0f;
    private static final float DEFAULT_HUD_SCALE = 1.0f;

    public final SectionSetting mainSection = new SectionSetting("General");
    public final BooleanSetting textShadow = new BooleanSetting("Text Shadow", "Draw text with vanilla shadow").setValue(true);
    public final BooleanSetting background = new BooleanSetting("Background", "Draw scoreboard-style background").setValue(false);
    public final ColorSetting textColor = new ColorSetting("Text Color", "Text for this widget").value(0xFFFFFFFF).noAlpha();
    public final BooleanSetting showWhileTyping = new BooleanSetting("Show While Typing", "Keep the panel visible while entering chat text").setValue(true);
    public final BooleanSetting border = new BooleanSetting("Border", "Outline the background").visible(background::isValue);
    public final ValueSetting borderThickness = new ValueSetting("Border Thickness", "Width of the inner edge")
            .range(0.5f, 3f).step(0.5f).setValue(0.5f).visible(() -> background.isValue() && border.isValue());
    public final ColorSetting borderColor = new ColorSetting("Border Color", "Tint the edge of the panel")
            .value(0x9F000000).visible(() -> background.isValue() && border.isValue());
    public final SelectSetting backgroundPreset = new SelectSetting("Background Preset", "Choose preset background style")
            .value(
                    "Vanilla",
                    "Blue",
                    "Mocha Gold",
                    "Rose Quartz",
                    "Emerald Frost",
                    "Arctic Mint",
                    "Crimson Silk",
                    "Solar Ember",
                    "Midnight Bloom",
                    "Desert Mirage",
                    "Sapphire Steel",
                    "Velvet Plum",
                    "Frosted Peach",
                    "Moss Smoke",
                    "Polar Night",
                    "Snow",
                    "Obsidian",
                    "Nebula",
                    "Coral",
                    "Jade",
                    "Sunset",
                    "Violet",
                    "Ocean",
                    "Custom Color"
            )
            .selected("Vanilla")
            .visible(() -> background.isValue());
    public final ValueSetting colorBrightness = new ValueSetting("Color Brightness", "Adjust main color brightness")
            .range(0, 200)
            .setValue(100)
            .visible(() -> background.isValue() && !isVanillaPreset() && !isCustomColorPreset());
    public final ValueSetting backgroundOpacity = new ValueSetting("Background Opacity", "Custom background opacity")
            .range(0, 100)
            .setValue(30)
            .visible(() -> background.isValue() && !isVanillaPreset());
    public final ColorSetting customBackgroundColor = new ColorSetting("Custom Background Color", "Color used by the custom HUD background")
            .value(0xFF203447)
            .noAlpha()
            .popupRow()
            .visible(() -> background.isValue() && isCustomColorPreset());
    public final ValueSetting backgroundBlurRadius = new ValueSetting("Background Blur Radius", "Blur radius for HUD background")
            .range(0.0f, 32.0f)
            .step(0.25f)
            .setValue(0)
            .visible(() -> background.isValue());
    public final SectionSetting colorSection = new SectionSetting("Background Settings").visible(background::isValue);
    public final SectionSetting otherSection = new SectionSetting("Equipment");
    public final ValueSetting cornerRounding = new ValueSetting("Corner Rounding", "Round this HUD background's corners")
            .range(0.0F, 10.0F)
            .step(0.5F)
            .setValue(0.0F)
            .visible(() -> background.isValue());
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

    private final HudBuffer hudBuffer = new HudBuffer();

    private float hudX = DEFAULT_HUD_X;
    private float hudY = DEFAULT_HUD_Y;
    private float hudScale = DEFAULT_HUD_SCALE;
    private int hudRefWidth = -1, hudRefHeight = -1;
    private float hudLayoutWidth, hudLayoutHeight;
    private boolean followAnchor = true;

    public final boolean followsHudAnchor() { return followAnchor; }
    public final void restoreHudAnchor() { followAnchor = true; }

    public void setHudLayoutSize(float width, float height) {
        hudLayoutWidth = Float.isFinite(width) ? Math.max(0, width) : 0;
        hudLayoutHeight = Float.isFinite(height) ? Math.max(0, height) : 0;
    }
    public float getHudLayoutWidth() { return hudLayoutWidth; }
    public float getHudLayoutHeight() { return hudLayoutHeight; }

    public static ArmorHud getInstance() {
        return INSTANCE;
    }

    private ArmorHud() {
        super("armor_hud", "Armor", ModuleCategory.HUD, true, false);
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

    public HudBuffer getHudBuffer() {
        return hudBuffer;
    }

    public boolean hasActiveBackgroundBlur() {

        return background.isValue() && backgroundBlurRadius.getValue() > 0.0f;
    }

    public final RectHudModule.Position hudPosition() {
        resolveForCurrentScreen();
        return new RectHudModule.Position(hudX, hudY);
    }

    public float getHudX() {
        resolveForCurrentScreen();
        return hudX;
    }

    public void setHudX(float hudX) {
        resolveForCurrentScreen();
        if (this.hudX != hudX) followAnchor = false;
        this.hudX = hudX;
        syncStoredHudRatios();
    }

    public float getHudY() {
        resolveForCurrentScreen();
        return hudY;
    }

    public void setHudY(float hudY) {
        resolveForCurrentScreen();
        if (this.hudY != hudY) followAnchor = false;
        this.hudY = hudY;
        syncStoredHudRatios();
    }

    public void resetHudTransform() {
        restoreHudAnchor();
        setHudLayoutSize(0, 0);
        this.hudX = DEFAULT_HUD_X;
        this.hudY = DEFAULT_HUD_Y;
        this.hudScale = DEFAULT_HUD_SCALE;
        syncStoredHudRatios();
    }

    public float getHudScale() {
        return hudScale;
    }

    public float getRenderHudScale() {
        return hudScale * HudScaleLimits.RENDER_MULTIPLIER;
    }

    public void setHudScale(float hudScale) {
        this.hudScale = HudScaleLimits.clamp(hudScale);
    }

    public float getMinHudScale() {
        return HudScaleLimits.MIN;
    }

    public float getMaxHudScale() {
        return HudScaleLimits.MAX;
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

    public int getResolvedBackgroundColor(net.minecraft.client.MinecraftClient client) {
        if (isVanillaPreset()) {
            return client.options.getTextBackgroundColor(RectHudModule.DEFAULT_BACKGROUND_OPACITY);
        }
        if (isCustomColorPreset()) {
            return applyColorOptions(customBackgroundColor.getColor());
        }
        var palette = MenuPalettes.byName(backgroundPreset.getSelected());
        int presetColor = adjustBrightness(palette.chipActive(), colorBrightness.getValue() / 100.0f);
        int alpha = MathHelper.clamp(Math.round((backgroundOpacity.getValue() / 100.0f) * 255.0f), 0, 255);
        return (alpha << 24) | (presetColor & 0x00FFFFFF);
    }

    private boolean isVanillaPreset() {
        return "Vanilla".equalsIgnoreCase(backgroundPreset.getSelected());
    }

    public boolean isCustomColorPreset() {
        return "Custom Color".equalsIgnoreCase(backgroundPreset.getSelected());
    }

    private int applyColorOptions(int color) {
        int alpha = MathHelper.clamp(Math.round(((color >>> 24) & 0xFF) * (backgroundOpacity.getValue() / 100.0F)), 0, 255);
        return (alpha << 24) | (color & 0x00FFFFFF);
    }

    private static int adjustBrightness(int color, float multiplier) {
        int r = MathHelper.clamp(Math.round(((color >>> 16) & 0xFF) * multiplier), 0, 255);
        int g = MathHelper.clamp(Math.round(((color >>> 8) & 0xFF) * multiplier), 0, 255);
        int b = MathHelper.clamp(Math.round((color & 0xFF) * multiplier), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    public float getHudXRatio() {
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return 0.0f;
        }
        resolveForCurrentScreen();
        return MathHelper.clamp(hudX / Math.max(1.0f, client.getWindow().getWidth()), 0.0f, 1.0f);
    }

    public float getHudYRatio() {
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return 0.0f;
        }
        resolveForCurrentScreen();
        return MathHelper.clamp(hudY / Math.max(1.0f, client.getWindow().getHeight()), 0.0f, 1.0f);
    }

    public void setHudXRatio(float ratio) {
        followAnchor = false;
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudX = MathHelper.clamp(ratio, 0, 1) * Math.max(1, client.getWindow().getWidth());
            syncStoredHudRatios();
        }
    }

    public void setHudYRatio(float ratio) {
        followAnchor = false;
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudY = MathHelper.clamp(ratio, 0, 1) * Math.max(1, client.getWindow().getHeight());
            syncStoredHudRatios();
        }
    }

    private void syncStoredHudRatios() {
        net.minecraft.client.MinecraftClient client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return;
        }
        hudRefWidth = client.getWindow().getWidth();
        hudRefHeight = client.getWindow().getHeight();
    }
    private void resolveForCurrentScreen() {
        var client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        int width = client.getWindow().getWidth(), height = client.getWindow().getHeight();
        if (width <= 0 || height <= 0) return;
        if (followsHudAnchor()) {
            HudPlacement anchor = HudPlacement.ARMOR;
            hudX = anchor.x(width, hudLayoutWidth);
            hudY = anchor.y(height, hudLayoutHeight);
            hudRefWidth = width;
            hudRefHeight = height;
            return;
        }
        if (hudRefWidth <= 0 || hudRefHeight <= 0) { syncStoredHudRatios(); return; }
        if (width == hudRefWidth && height == hudRefHeight) return;
        hudX = vorga.phazeclient.api.system.hud.HudPositionMath.rescale(hudX, hudRefWidth, width, hudLayoutWidth);
        hudY = vorga.phazeclient.api.system.hud.HudPositionMath.rescale(hudY, hudRefHeight, height, hudLayoutHeight);
        hudRefWidth = width; hudRefHeight = height;
    }
    public void setHudPosition(float x, float y, int refWidth, int refHeight) {
        followAnchor = false;
        hudX = x; hudY = y;
        if (refWidth > 0 && refHeight > 0) { hudRefWidth = refWidth; hudRefHeight = refHeight; }
        else syncStoredHudRatios();
    }
    public void setHudPositionRatio(float xRatio, float yRatio) {
        followAnchor = false;
        var client = net.minecraft.client.MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        hudX = MathHelper.clamp(xRatio, 0, 1) * Math.max(1, client.getWindow().getWidth());
        hudY = MathHelper.clamp(yRatio, 0, 1) * Math.max(1, client.getWindow().getHeight());
        syncStoredHudRatios();
    }
    public int getHudRefWidth() { return hudRefWidth; }
    public int getHudRefHeight() { return hudRefHeight; }
    public void setHudReference(int width, int height) {
        hudRefWidth = width; hudRefHeight = height;
    }
}
