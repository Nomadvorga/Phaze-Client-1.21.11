package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.effect.StatusEffectInstance;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.MultiSelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class PotionHud extends RectHudModule {
    private static final PotionHud INSTANCE = new PotionHud();

    public final BooleanSetting showInInventory = new BooleanSetting("Show In Inventory", "Keep the vanilla effects list beside the inventory").setValue(true);
    public final BooleanSetting hideModernIcons = new BooleanSetting("Hide Vanilla Icons", "Hide the vanilla effect icons in the top right").setValue(true);
    public final BooleanSetting minimal = new BooleanSetting("Minimal Mode", "Show icons and timers in a compact grid").setValue(false);
    public final BooleanSetting horizontal = new BooleanSetting("Horizontal Grid", "Fill each row before starting the next")
            .setValue(false).visible(minimal::isValue);
    public final BooleanSetting reversed = new BooleanSetting("Reversed Text", "Put the timer and name to the left of the icon")
            .setValue(false).visible(() -> !minimal.isValue());
    public final BooleanSetting formatted = new BooleanSetting("Formatted Durations", "Use hours, minutes and seconds").setValue(false);
    public final BooleanSetting uppercase = new BooleanSetting("Uppercase Names", "Draw effect names in capitals").setValue(false);
    public final BooleanSetting effectColors = new BooleanSetting("Use Effect Colors", "Use each potion's own color for its name").setValue(false);
    public final ColorSetting durationColor = new ColorSetting("Duration Color", "Color of the remaining time").value(-1).noAlpha();
    public final BooleanSetting excludePermanent = new BooleanSetting("Exclude Permanent", "Hide infinite effects and those longer than an hour").setValue(false);
    public final MultiSelectSetting excludedEffects = new MultiSelectSetting("Excluded Effects", "Hide these effects on the HUD")
            .value("Speed", "Slowness", "Haste", "Mining Fatigue", "Strength", "Instant Health", "Instant Damage", "Jump Boost",
                    "Nausea", "Regeneration", "Resistance", "Fire Resistance", "Water Breathing", "Invisibility", "Blindness",
                    "Night Vision", "Hunger", "Weakness", "Poison", "Wither", "Health Boost", "Absorption", "Saturation",
                    "Glowing", "Levitation", "Luck", "Unluck", "Slow Falling", "Conduit Power", "Dolphins Grace", "Bad Omen",
                    "Hero Of The Village", "Darkness", "Trial Omen", "Raid Omen", "Wind Charged", "Weaving", "Oozing", "Infested",
                    "Breath Of The Nautilus").selected();
    public final BooleanSetting showNames = new BooleanSetting("Show Names", "Show effect names above timers").setValue(true);
    public final SectionSetting colorsSection = new SectionSetting("Effect Names");
    public final BooleanSetting colorByType = new BooleanSetting(
            "Color By Type",
            "Tint the effect name by category: green = beneficial, red = harmful, white = neutral"
    ).setValue(true);
    public final BooleanSetting flashOnExpiry = new BooleanSetting(
            "Flash On Expiry",
            "Pulse the timer when the effect is about to expire"
    ).setValue(true);

    public final ValueSetting blinkDuration = new ValueSetting("Blink Duration", "Seconds before expiry to start pulsing")
            .range(2, 20).setValue(10).visible(flashOnExpiry::isValue);

    public boolean excluded(StatusEffectInstance effect) {
        if (excludePermanent.isValue() && permanent(effect)) return true;
        if (excludedEffects.getSelected().isEmpty()) return false;
        String key = effect.getEffectType().value().getTranslationKey();
        if (!key.startsWith("effect.minecraft.")) return false;
        String name = key.substring("effect.minecraft.".length()).replace('_', ' ');
        for (String excluded : excludedEffects.getSelected()) if (excluded.equalsIgnoreCase(name)) return true;
        return false;
    }

    private static boolean permanent(StatusEffectInstance effect) {
        return effect.isInfinite() || effect.getDuration() > 72_000;
    }

    public String formattedTime(StatusEffectInstance effect) {
        if (permanent(effect)) return "**:**";
        int seconds = Math.max(0, effect.getDuration() / 20);
        String time = seconds % 60 + "s";
        if (seconds >= 60) time = seconds / 60 % 60 + "m " + time;
        if (seconds >= 3600) time = seconds / 3600 + "h " + time;
        return time;
    }

    public static PotionHud getInstance() {
        return INSTANCE;
    }

    private PotionHud() {
        super("potion_hud", "Potions", ModuleCategory.HUD, 22.0f, 286.0f, 1.0f, PanelStyle.CHAT_AWARE);
        settings().remove(showBrackets);
        settings().remove(bracketColor);
        showNames.visible(() -> !minimal.isValue());
        uppercase.visible(() -> !minimal.isValue() && showNames.isValue());
        effectColors.visible(() -> !minimal.isValue() && showNames.isValue());
        colorByType.visible(() -> !minimal.isValue() && showNames.isValue() && !effectColors.isValue());
        textColor.visible(() -> colorByType.isVisible() && !colorByType.isValue());
        settings().remove(textColor);
        setup(new SectionSetting("Display"), showInInventory, hideModernIcons, minimal, horizontal, reversed,
                colorsSection, showNames, uppercase, effectColors, colorByType, textColor,
                new SectionSetting("Timer"), formatted, durationColor, flashOnExpiry, blinkDuration,
                new SectionSetting("Filters"), excludePermanent, excludedEffects);
        pair(showInInventory, hideModernIcons);
        pair(showNames, uppercase);
        pair(effectColors, colorByType);
        pair(formatted, durationColor);
        pair(flashOnExpiry, blinkDuration);
    }

    @Override
    public String getDescription() {
        return "Shows active potion effects on HUD with optional buff/debuff color coding";
    }

    @Override
    public String getIcon() {
        return "potion_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }
}
