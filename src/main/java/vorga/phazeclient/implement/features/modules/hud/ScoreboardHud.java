package vorga.phazeclient.implement.features.modules.hud;

import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ColorSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;

public final class ScoreboardHud extends RectHudModule {
    private static final ScoreboardHud INSTANCE = new ScoreboardHud();

    public static ScoreboardHud getInstance() {
        return INSTANCE;
    }

    private float sidebarWidth;
    public void setSidebarWidth(float width) { sidebarWidth = Math.max(0, width); }
    float sidebarWidth() { return sidebarWidth; }

    private boolean positionInitialized;
    public void restorePositionMode(Boolean automatic) {
        positionInitialized = automatic == null ? getHudX() != 0 || getHudY() != 0 : !automatic;
    }
    public boolean isPositionInitialized() { return positionInitialized; }
    public void setPositionInitialized(boolean value) { positionInitialized = value; }
    @Override public void setHudPosition(float x, float y, int width, int height) {
        super.setHudPosition(x, y, width, height); positionInitialized = true;
    }
    @Override public void setHudX(float x) { super.setHudX(x); positionInitialized = true; }
    @Override public void setHudY(float y) { super.setHudY(y); positionInitialized = true; }
    @Override public void setHudXRatio(float ratio) { super.setHudXRatio(ratio); positionInitialized = true; }
    @Override public void setHudYRatio(float ratio) { super.setHudYRatio(ratio); positionInitialized = true; }
    @Override public void setHudPositionRatio(float x, float y) { super.setHudPositionRatio(x, y); positionInitialized = true; }
    @Override public void resetHudTransform() { super.resetHudTransform(); positionInitialized = false; }
    public final BooleanSetting hideScoreboard = new BooleanSetting("Hide Scoreboard", "Hide the sidebar during gameplay").setValue(false);
    public final BooleanSetting showNumbers = new BooleanSetting("Show Numbers", "Display scores beside each entry").setValue(true);
    public final BooleanSetting showZeros = new BooleanSetting("Show Zeros", "Keep zero values in the scores column")
            .setValue(true).visible(showNumbers::isValue);
    public final ColorSetting headerColor = new ColorSetting("Header Color", "Background behind the scoreboard title")
            .value(0x50000000).visible(() -> background.isValue() && this.showTitle.isValue());
    public final BooleanSetting showTitle = new BooleanSetting("Show Title", "Show scoreboard title").setValue(true);

    private ScoreboardHud() {

        super("scoreboard_hud", "Scoreboard", 0.0f, 0.0f, 1.0f);

        textShadow.setDefaultValue(false);
        textShadow.setValue(false);
        settings().clear();
        setup(mainSection, hideScoreboard, background, border, borderThickness, borderColor,
                new SectionSetting("Display"), showTitle, headerColor, showNumbers, showZeros, textShadow, textColor,
                new SectionSetting("Background Settings"), backgroundPreset, customBackgroundColor,
                colorBrightness, backgroundOpacity, backgroundBlurRadius);
        pair(hideScoreboard, background);
        pair(borderThickness, borderColor);
        pair(showTitle, headerColor);
        pair(showNumbers, showZeros);
        pair(textShadow, textColor);
        pair(colorBrightness, backgroundOpacity);
    }

    @Override public float getRenderHudScale() {
        var client = net.minecraft.client.MinecraftClient.getInstance();
        return client == null || client.getWindow() == null ? super.getRenderHudScale()
                : getHudScale() * (float) client.getWindow().getScaleFactor();
    }

    @Override
    public String getDescription() {
        return "Modify vanilla scoreboard with blur, custom colors, position, and scale";
    }

    @Override
    public String getIcon() {
        return "scoreboard_hud.png";
    }

    @Override
    public float getIconSize() {
        return 21.0F;
    }

    public boolean shouldUseVanillaColors() {
        return background.isValue() && isVanillaPreset();
    }
}
