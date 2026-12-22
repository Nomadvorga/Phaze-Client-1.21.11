package vorga.phazeclient.implement.features.modules.client;

import com.google.gson.JsonObject;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.implement.cosmetics.CosmeticsState.CosmeticType;
import java.util.EnumMap;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SelectSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.Lang;
import vorga.phazeclient.base.util.color.ColorPalette;
import vorga.phazeclient.base.util.color.ThemeColorPalette;
import vorga.phazeclient.implement.menu.MenuPalette;
import vorga.phazeclient.implement.menu.MenuPalettes;
import vorga.phazeclient.implement.menu.MenuStyle;
import vorga.phazeclient.implement.menu.MenuUiSettings;

public final class Theme extends Module {
    private static final Theme INSTANCE = new Theme();

    public static Theme getInstance() {
        return INSTANCE;
    }

    private ColorPalette currentPalette = new ThemeColorPalette(MenuPalettes.LUNAR_BLUE);
    private boolean guiScaleAdjustmentActive;
    private boolean syncingGuiScale;
    private float pendingGuiScale = MenuUiSettings.DEFAULT_GUI_SCALE;

    public final SelectSetting menuTheme = new SelectSetting("Theme", "Menu & HUD theme preset")
            .value(
                    "Lunar Blue",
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
                    "Ocean"
            )
            .selected("Lunar Blue");

    public final ValueSetting blurRadius = new ValueSetting("Blur Radius", "Adjust background blur strength")
            .range(0, 32)
            .setValue(16);

    public final ValueSetting guiScale = new ValueSetting("GUI Scale", "Scale the entire Phaze GUI")
            .range(0.90F, MenuUiSettings.MAX_GUI_SCALE)
            .step(0.1F)
            .setValue(MenuUiSettings.DEFAULT_GUI_SCALE)
            .onChange(this::applyGuiScale);

    public final ColorSetting hudTextColor = new ColorSetting(
            "Hud Text Color",
            "Default color for HUD text that does not use its own dynamic tint"
    )
            .value(0xFFFFFFFF)
            .noAlpha()
            .popupRow();

    public final SelectSetting language = new SelectSetting("Language", "UI language for menu strings")
            .value(Lang.EN, Lang.RU)
            .selected(Lang.EN);

    public final BooleanSetting hideMyPets = new BooleanSetting(
            "Hide My Pets in First Person", "Hide your pets in first-person view").setValue(false);
    public final BooleanSetting hideAllOtherCosmetics = new BooleanSetting(
            "Hide All Other Cosmetics", "Hide cosmetics worn by other players").setValue(false);
    private final EnumMap<CosmeticType, BooleanSetting> hiddenCosmetics = new EnumMap<>(CosmeticType.class);

    public boolean hidesOtherCosmetic(CosmeticType type) {
        return hideAllOtherCosmetics.isValue() || hiddenCosmetics.get(type).isValue();
    }

    public void migrateCosmeticVisibility(JsonObject values) {
        String key = hideAllOtherCosmetics.getRawName();
        var legacy = values.get("Render Other Player Cosmetics");
        if (!values.has(key) && legacy != null && legacy.isJsonPrimitive()) {
            values.addProperty(key, !legacy.getAsBoolean());
        }
    }

    private void setupCosmetics() {
        hideAllOtherCosmetics.setFullWidth(true);
        hideMyPets.setFullWidth(true);
        setup(new SectionSetting("Cosmetics"), hideAllOtherCosmetics, hideMyPets);
        for (CosmeticType type : CosmeticType.values()) {
            String label = switch (type) {
                case WING -> "Hide Wings";
                case HAT -> "Hide Hats";
                case GLOVES -> "Hide Gloves";
                case HAND_EFFECT -> "Hide Hand Effects";
                case BOOTS -> "Hide Boots";
                case HALO -> "Hide Halos";
                case BACK -> "Hide Back Pieces";
                case PET -> "Hide Pets";
                case TAIL -> "Hide Tails";
                case TRAIL -> "Hide Trails";
                case NECK -> "Hide Accessories";
                case AURA -> "Hide Auras";
                case JACKET -> "Hide Jackets";
            };
            BooleanSetting toggle = new BooleanSetting(label, "Only affects other players")
                    .setValue(false).visible(() -> !hideAllOtherCosmetics.isValue());
            toggle.setFullWidth(true);
            hiddenCosmetics.put(type, toggle);
            setup(toggle);
        }
    }

    public final BooleanSetting customLoadingScreen = new BooleanSetting(
            "Custom Loading Screen",
            "Use the custom Phaze splash screen instead of Minecraft's vanilla screen"
    ).setValue(true).onChange(MenuUiSettings::syncCustomLoadingScreenEnabled);

    public final BooleanSetting fullLogs = new BooleanSetting(
            "Full Logs",
            "Summarize mixin calls, player actions, Phaze GUI and errors once per second in Phaze/logs. Managed logs are limited to 64 MiB"
    ).setValue(false).onChange(vorga.phazeclient.api.system.logging.FullLogRuntime::setEnabled);

    private Theme() {
        super("themes", "Settings", ModuleCategory.OTHER, false, false);
        hudTextColor.setFullWidth(true);
        language.setFullWidth(true);
        guiScale.setFullWidth(true);
        customLoadingScreen.setFullWidth(true);
        fullLogs.setFullWidth(true);
        setup(menuTheme, blurRadius, language, hudTextColor, guiScale, customLoadingScreen, fullLogs);
        setupCosmetics();

        Lang.setActive(language.getSelected());

        applyTheme();
        applyMenuTheme();
    }

    public void syncLanguage() {
        Lang.setActive(language.getSelected());
    }

    public float getFadeSpeed() {
        return 1.0f;
    }

    public int[] getClientColors() {
        MenuPalette palette = getCurrentMenuPalette();
        return new int[]{palette.chipActive(), palette.chipNew(), palette.accentGreen()};
    }

    public ColorPalette getCurrentPalette() {
        applyTheme();
        return currentPalette;
    }

    public MenuPalette getCurrentMenuPalette() {
        return MenuPalettes.byName(menuTheme.getSelected());
    }

    public float getMenuBlurRadius() {
        float value = blurRadius.getValue();
        return (float) (Math.log1p(value) * 1.5);
    }

    public float getHudBlurQualityMultiplier() {
        return 0.03f + (0.70f * 0.70f * 0.97f);
    }

    public int getHudBlurMode() {
        return 2;
    }

    public float getHudBlurRadiusMultiplier() {
        return 2.5f;
    }

    public int getHudTextColor() {
        return 0xFF000000 | (hudTextColor.getColor() & 0x00FFFFFF);
    }

    public void syncGuiScale(float value) {
        syncingGuiScale = true;
        try {
            guiScale.setValue(value);
            pendingGuiScale = guiScale.getValue();
        } finally {
            syncingGuiScale = false;
        }
    }

    private void applyGuiScale(float value) {
        if (syncingGuiScale) return;
        float clamped = Math.max(0.90F, Math.min(MenuUiSettings.MAX_GUI_SCALE, value));
        if (Float.compare(value, clamped) != 0) {
            guiScale.setValue(clamped);
            return;
        }
        pendingGuiScale = clamped;
        if (guiScaleAdjustmentActive) {
            return;
        }
        MenuUiSettings.getInstance().setGuiScale(clamped);
    }

    public void beginGuiScaleAdjustment() {
        guiScaleAdjustmentActive = true;
        pendingGuiScale = guiScale.getValue();
    }

    public void endGuiScaleAdjustment() {
        if (!guiScaleAdjustmentActive) return;
        guiScaleAdjustmentActive = false;
        applyGuiScale(pendingGuiScale);
    }

    @Override
    public String getDescription() {
        return "GUI themes, scale, language, blur, and loading screen settings";
    }

    @Override
    public boolean isVisible() {
        return false;
    }

    @Override
    public boolean showIconInSettings() {
        return false;
    }

    public void applyMenuTheme() {
        MenuStyle.apply(getCurrentMenuPalette());
    }

    public void applyTheme() {
        currentPalette = new ThemeColorPalette(getCurrentMenuPalette());
    }
}
