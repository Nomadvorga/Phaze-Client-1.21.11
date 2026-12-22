package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.client.MinecraftClient;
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
import vorga.phazeclient.api.system.hud.HudPositionMath;
import vorga.phazeclient.implement.menu.MenuPalettes;

public abstract class RectHudModule extends Module {
    public static final float MAX_HUD_SCALE = HudScaleLimits.MAX;
    private static final float DEFAULT_HUD_X = 22.0f;
    private static final float DEFAULT_HUD_Y = 22.0f;
    private static final float DEFAULT_HUD_SCALE = 1.0f;
    private final float defaultHudX;
    private final float defaultHudY;
    private final float defaultHudScale;

    public final SectionSetting mainSection = new SectionSetting("General");
    public final BooleanSetting textShadow = new BooleanSetting("Text Shadow", "Draw text with vanilla shadow").setValue(true);
    public final BooleanSetting background = new BooleanSetting("Background", "Draw scoreboard-style background").setValue(true);
    public final BooleanSetting showBrackets = new BooleanSetting("Show Brackets", "Show brackets around text when background is disabled").setValue(false).visible(() -> !background.isValue());
    public final SelectSetting backgroundPreset = createBackgroundPreset(background);

    static SelectSetting createBackgroundPreset(BooleanSetting background) {
        return new SelectSetting("Background Preset", "Choose preset background style") {
            @Override
            public void setSelected(String value) {
                // Profiles may refer to a retired background preset.
                super.setSelected(getList().contains(value) ? value : getDefaultSelected());
            }
        }
            .value(
                    "Vanilla",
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
                    "Ocean",
                    "Custom Color"
            )
            .selected("Vanilla")
            .visible(() -> background.isValue());
    }
    public final ValueSetting colorBrightness = new ValueSetting("Color Brightness", "Adjust main color brightness")
            .range(0, 200)
            .setValue(100)
            .visible(() -> background.isValue() && !isVanillaPreset() && !isCustomColorPreset());
    public final ValueSetting backgroundOpacity = new ValueSetting("Background Opacity", "Custom background opacity")
            .range(0, 100)
            .setValue(50)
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

    public final SectionSetting colorSection = new SectionSetting("Color Settings")
            .visible(() -> background.isValue());
    public final SectionSetting otherSection = new SectionSetting("Other");
    public final ValueSetting cornerRounding = new ValueSetting("Corner Rounding", "Round this HUD background's corners")
            .range(0.0F, 10.0F)
            .step(0.5F)
            .setValue(0.0F)
            .visible(() -> background.isValue());

    private final HudBuffer hudBuffer = new HudBuffer();

    private float hudX = DEFAULT_HUD_X;
    private float hudY = DEFAULT_HUD_Y;
    private float hudScale = DEFAULT_HUD_SCALE;
    private int hudRefWidth = -1, hudRefHeight = -1;
    private float hudLayoutWidth, hudLayoutHeight;

    protected boolean usesGuiCoordinates() { return false; }
    private int screenWidth(MinecraftClient client) {
        return usesGuiCoordinates() ? client.getWindow().getScaledWidth() : client.getWindow().getWidth();
    }
    private int screenHeight(MinecraftClient client) {
        return usesGuiCoordinates() ? client.getWindow().getScaledHeight() : client.getWindow().getHeight();
    }
    public void setHudLayoutSize(float width, float height) {
        hudLayoutWidth = Float.isFinite(width) ? Math.max(0, width) : 0;
        hudLayoutHeight = Float.isFinite(height) ? Math.max(0, height) : 0;
    }
    public float getHudLayoutWidth() { return hudLayoutWidth; }
    public float getHudLayoutHeight() { return hudLayoutHeight; }

    protected RectHudModule(String name, String visibleName) {
        this(name, visibleName, DEFAULT_HUD_X, DEFAULT_HUD_Y, DEFAULT_HUD_SCALE);
    }

    protected RectHudModule(String name, String visibleName, float defaultHudX, float defaultHudY, float defaultHudScale) {
        this(name, visibleName, ModuleCategory.HUD, defaultHudX, defaultHudY, defaultHudScale);
    }

    protected RectHudModule(String name, String visibleName, ModuleCategory category, float defaultHudX, float defaultHudY, float defaultHudScale) {
        super(name, visibleName, category, true, false);
        this.defaultHudX = defaultHudX;
        this.defaultHudY = defaultHudY;
        this.defaultHudScale = defaultHudScale;
        this.hudX = defaultHudX;
        this.hudY = defaultHudY;
        this.hudScale = defaultHudScale;
        mainSection.setFullWidth(true);
        textShadow.setFullWidth(true);
        background.setFullWidth(true);
        showBrackets.setFullWidth(true);
        backgroundPreset.setFullWidth(true);
        colorBrightness.setFullWidth(true);
        backgroundOpacity.setFullWidth(true);
        customBackgroundColor.setFullWidth(true);
        backgroundBlurRadius.setFullWidth(true);
        otherSection.setFullWidth(true);
        cornerRounding.setFullWidth(true);
        setup(mainSection, textShadow, background, showBrackets, colorSection, backgroundPreset, colorBrightness, backgroundOpacity,
                customBackgroundColor, backgroundBlurRadius,
                otherSection, cornerRounding);
    }

    public float getHudX() {
        resolveForCurrentScreen();
        return hudX;
    }

    public void setHudX(float hudX) {
        resolveForCurrentScreen();
        this.hudX = hudX;
        syncStoredHudRatios();
    }

    public float getHudY() {
        resolveForCurrentScreen();
        return hudY;
    }

    public void setHudY(float hudY) {
        resolveForCurrentScreen();
        this.hudY = hudY;
        syncStoredHudRatios();
    }

    public float getHudScale() {
        return hudScale;
    }

    public float getRenderHudScale() {
        return hudScale * HudScaleLimits.RENDER_MULTIPLIER;
    }

    public void setHudScale(float hudScale) {
        this.hudScale = MathHelper.clamp(hudScale, getMinHudScale(), getMaxHudScale());
    }

    public float getMinHudScale() {
        return HudScaleLimits.MIN;
    }

    public float getMaxHudScale() {
        return HudScaleLimits.MAX;
    }

    public HudBuffer getHudBuffer() {
        return hudBuffer;
    }

    public boolean hasActiveBackgroundBlur() {

        return background.isValue() && backgroundBlurRadius.getValue() > 0.0f;
    }

    public void resetHudTransform() {
        setHudLayoutSize(0, 0);
        this.hudX = defaultHudX;
        this.hudY = defaultHudY;
        this.hudScale = defaultHudScale;
        syncStoredHudRatios();
    }

    public float getHudXRatio() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return 0.0f;
        }
        resolveForCurrentScreen();
        return MathHelper.clamp(hudX / Math.max(1.0f, screenWidth(client)), 0.0f, 1.0f);
    }

    public float getHudYRatio() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return 0.0f;
        }
        resolveForCurrentScreen();
        return MathHelper.clamp(hudY / Math.max(1.0f, screenHeight(client)), 0.0f, 1.0f);
    }

    public void setHudXRatio(float ratio) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudX = MathHelper.clamp(ratio, 0.0f, 1.0f) * Math.max(1, screenWidth(client));
            syncStoredHudRatios();
        }
    }

    public void setHudYRatio(float ratio) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudY = MathHelper.clamp(ratio, 0.0f, 1.0f) * Math.max(1, screenHeight(client));
            syncStoredHudRatios();
        }
    }

    public int getResolvedBackgroundColor(MinecraftClient client) {
        if (isVanillaPreset()) {
            return client.options.getTextBackgroundColor(0.5F);
        }
        if (isCustomColorPreset()) {
            return applyColorOptions(customBackgroundColor.getColor());
        }
        var palette = MenuPalettes.byName(backgroundPreset.getSelected());
        int presetColor = adjustBrightness(palette.chipActive(), colorBrightness.getValue() / 100.0f);
        int alpha = MathHelper.clamp(Math.round((backgroundOpacity.getValue() / 100.0f) * 255.0f), 0, 255);
        return (alpha << 24) | (presetColor & 0x00FFFFFF);
    }

    protected boolean isVanillaPreset() {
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

    private void syncStoredHudRatios() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) {
            return;
        }
        hudRefWidth = screenWidth(client);
        hudRefHeight = screenHeight(client);
    }

    private void resolveForCurrentScreen() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        int width = screenWidth(client), height = screenHeight(client);
        if (width <= 0 || height <= 0) return;
        if (hudRefWidth <= 0 || hudRefHeight <= 0) { syncStoredHudRatios(); return; }
        if (width == hudRefWidth && height == hudRefHeight) return;
        hudX = HudPositionMath.rescale(hudX, hudRefWidth, width, hudLayoutWidth);
        hudY = HudPositionMath.rescale(hudY, hudRefHeight, height, hudLayoutHeight);
        hudRefWidth = width;
        hudRefHeight = height;
    }
    public void setHudPosition(float x, float y, int refWidth, int refHeight) {
        hudX = x; hudY = y;
        if (refWidth > 0 && refHeight > 0) { hudRefWidth = refWidth; hudRefHeight = refHeight; }
        else syncStoredHudRatios();
    }
    public void setHudPositionRatio(float xRatio, float yRatio) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client == null || client.getWindow() == null) return;
        hudX = MathHelper.clamp(xRatio, 0, 1) * Math.max(1, screenWidth(client));
        hudY = MathHelper.clamp(yRatio, 0, 1) * Math.max(1, screenHeight(client));
        syncStoredHudRatios();
    }
    public int getHudRefWidth() { return hudRefWidth; }
    public int getHudRefHeight() { return hudRefHeight; }
    public void setHudReference(int width, int height) {
        hudRefWidth = width; hudRefHeight = height;
    }
}
