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
    static final float DEFAULT_BACKGROUND_OPACITY = 111.0F / 255.0F;
    private static final int PANEL_WIDTH = 56;
    private static final int PANEL_HEIGHT = 18;
    private static final int TEXT_INSET = 4;
    private static final float DEFAULT_HUD_X = 22.0f;
    private static final float DEFAULT_HUD_Y = 22.0f;
    private static final float DEFAULT_HUD_SCALE = 1.0f;
    private final float defaultHudX;
    private final float defaultHudY;
    private final float defaultHudScale;

    public final SectionSetting mainSection = new SectionSetting("General");
    public final BooleanSetting textShadow = new BooleanSetting("Text Shadow", "Draw text with vanilla shadow").setValue(true);
    public final BooleanSetting fixedHeight = new BooleanSetting("Fixed Height", "Keep a minimum panel height").setValue(true);
    public final ValueSetting panelHeight = new ValueSetting("Panel Height", "Height before HUD scaling")
            .range(10, 22).setValue(PANEL_HEIGHT);
    public final BooleanSetting fixedWidth = new BooleanSetting("Fixed Width", "Keep a minimum width as values change").setValue(true);
    public final ValueSetting panelWidth = new ValueSetting("Panel Width", "Width before HUD scaling")
            .range(40, 80).setValue(PANEL_WIDTH);

    private boolean widthConfigurable;

    protected final void setupTextPanel() {
        setupTextPanel(50, 62);
    }

    protected final void setupTextPanel(int minWidth, int maxWidth) {
        setupTextPanel(minWidth, PANEL_WIDTH, maxWidth);
    }

    protected final void setupTextPanel(int minWidth, int defaultWidth, int maxWidth) {
        if (minWidth > 0) {
            widthConfigurable = true;
            fixedWidth.visible(background::isValue);
            panelWidth.visible(() -> background.isValue() && fixedWidth.isValue());
            panelWidth.range(minWidth, maxWidth).setDefaultValue((float) defaultWidth).setValue(defaultWidth);
            pair(fixedWidth, panelWidth);
        }
        fixedHeight.visible(background::isValue);
        panelHeight.visible(() -> background.isValue() && fixedHeight.isValue());
        pair(fixedHeight, panelHeight);
        setup(otherSection);
        if (widthConfigurable) setup(fixedWidth, panelWidth);
        setup(fixedHeight, panelHeight);
    }

    public final float textPanelWidth(float textWidth) {
        float content = textWidth + (background.isValue() ? 2 * TEXT_INSET : 0);
        return widthConfigurable && background.isValue() && fixedWidth.isValue() ? Math.max(panelWidth.getValue(), content) : content;
    }

    public static float textPanelX(float width, float textWidth) {
        return (width - textWidth) * 0.5f;
    }

    public final float textPanelHeight(int fontHeight) {
        return background.isValue() && fixedHeight.isValue() ? Math.max(fontHeight, panelHeight.getValue())
                : fontHeight + (background.isValue() ? 2 * TEXT_INSET : 0);
    }

    public final BooleanSetting background = new BooleanSetting("Background", "Draw scoreboard-style background").setValue(true);
    public final BooleanSetting showBrackets = new BooleanSetting("Show Brackets", "Show brackets around text when background is disabled").setValue(false).visible(() -> !background.isValue());
    public final ColorSetting bracketColor = new ColorSetting("Bracket Color", "Color of the brackets around this value")
            .value(0xFFFFFFFF).noAlpha().visible(() -> !background.isValue() && showBrackets.isValue() && settings().contains(showBrackets) && showBrackets.isVisible());
    public final ColorSetting textColor = new ColorSetting("Text Color", "Text for this widget").value(0xFFFFFFFF).noAlpha();
    public final BooleanSetting showWhileTyping = new BooleanSetting("Show While Typing", "Keep the panel visible while entering chat text").setValue(true);
    public final BooleanSetting border = new BooleanSetting("Border", "Outline the background").visible(background::isValue);
    public final ValueSetting borderThickness = new ValueSetting("Border Thickness", "Width of the inner edge")
            .range(0.5f, 3f).step(0.5f).setValue(0.5f).visible(() -> background.isValue() && border.isValue());
    public final ColorSetting borderColor = new ColorSetting("Border Color", "Tint the edge of the panel")
            .value(0x9F000000).visible(() -> background.isValue() && border.isValue());
    public final SelectSetting backgroundPreset = createBackgroundPreset(background);

    static SelectSetting createBackgroundPreset(BooleanSetting background) {
        return new SelectSetting("Background Preset", "Choose preset background style") {
            @Override
            public void setSelected(String value) {
                super.setSelected(getList().contains(value) ? value : getDefaultSelected());
            }
        }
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

    public final SectionSetting colorSection = new SectionSetting("Background Settings")
            .visible(() -> background.isValue());
    public final SectionSetting otherSection = new SectionSetting("Panel Size");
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
    private boolean followAnchor = true;
    private final HudPlacement placement;

    public final boolean followsHudAnchor() { return placement != null && followAnchor; }
    public final void restoreHudAnchor() { followAnchor = true; }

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
    // Resolve one axis at a time when a neighbouring widget needs our edge.
    final float anchoredBottom() {
        return placement.rowY(this, screenHeight(MinecraftClient.getInstance()), hudLayoutHeight) + hudLayoutHeight;
    }
    final float anchoredRight() {
        return placement.x(screenWidth(MinecraftClient.getInstance()), hudLayoutWidth) + hudLayoutWidth;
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
        placement = HudPlacement.forModule(name);
        this.defaultHudX = defaultHudX;
        this.defaultHudY = defaultHudY;
        this.defaultHudScale = defaultHudScale;
        this.hudX = defaultHudX;
        this.hudY = defaultHudY;
        this.hudScale = defaultHudScale;
        if (this instanceof PaperDoll) {
            setup(mainSection, textShadow, background, showBrackets, colorSection, backgroundPreset, colorBrightness, backgroundOpacity,
                    customBackgroundColor, backgroundBlurRadius, otherSection, cornerRounding);
            return;
        }
        setup(mainSection, background, border, borderThickness, borderColor);
        pair(background, border);
        pair(borderThickness, borderColor);
        if (this instanceof CoordinatesHud || this instanceof PotionHud) setup(showWhileTyping);
        setup(new SectionSetting("Text Settings"), textShadow, textColor, showBrackets, bracketColor);
        pair(textShadow, textColor);
        pair(showBrackets, bracketColor);
        setupHudBackground();
    }

    protected final void setupHudBackground() {
        setup(colorSection, backgroundPreset, customBackgroundColor, colorBrightness, backgroundOpacity,
                backgroundBlurRadius, cornerRounding);
        pair(colorBrightness, backgroundOpacity);
        pair(backgroundBlurRadius, cornerRounding);
    }

    public record Position(float x, float y) {}

    public final Position hudPosition() {
        resolveForCurrentScreen();
        return new Position(hudX, hudY);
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

    public boolean drawsBackground() { return background.isValue(); }

    public boolean hasActiveBackgroundBlur() {
        return drawsBackground() && backgroundBlurRadius.getValue() > 0.0f;
    }

    public void resetHudTransform() {
        restoreHudAnchor();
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
        followAnchor = false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudX = MathHelper.clamp(ratio, 0.0f, 1.0f) * Math.max(1, screenWidth(client));
            syncStoredHudRatios();
        }
    }

    public void setHudYRatio(float ratio) {
        followAnchor = false;
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.getWindow() != null) {
            this.hudY = MathHelper.clamp(ratio, 0.0f, 1.0f) * Math.max(1, screenHeight(client));
            syncStoredHudRatios();
        }
    }

    public int getResolvedBackgroundColor(MinecraftClient client) {
        if (isVanillaPreset()) {
            return client.options.getTextBackgroundColor(DEFAULT_BACKGROUND_OPACITY);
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
        if (followsHudAnchor()) {
            hudX = placement.columnX(this, width, hudLayoutWidth);
            hudY = placement.rowY(this, height, hudLayoutHeight);
            hudRefWidth = width;
            hudRefHeight = height;
            return;
        }
        if (hudRefWidth <= 0 || hudRefHeight <= 0) { syncStoredHudRatios(); return; }
        if (width == hudRefWidth && height == hudRefHeight) return;
        hudX = HudPositionMath.rescale(hudX, hudRefWidth, width, hudLayoutWidth);
        hudY = HudPositionMath.rescale(hudY, hudRefHeight, height, hudLayoutHeight);
        hudRefWidth = width;
        hudRefHeight = height;
    }
    public void setHudPosition(float x, float y, int refWidth, int refHeight) {
        followAnchor = false;
        hudX = x; hudY = y;
        if (refWidth > 0 && refHeight > 0) { hudRefWidth = refWidth; hudRefHeight = refHeight; }
        else syncStoredHudRatios();
    }
    public void setHudPositionRatio(float xRatio, float yRatio) {
        followAnchor = false;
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
