package vorga.phazeclient.implement.config;

/** Values owned by the menu. Reading a profile must not initialize any screen or renderer. */
public interface MenuPreferences {
    int PANORAMA_SPEED_SCALE_VERSION = 3;
    double DEFAULT_PANORAMA_SPEED = 10.0D;
    int DEFAULT_GUI_FPS_LIMIT = 240;
    float DEFAULT_GUI_SCALE = 1.0F;
    String DEFAULT_PANORAMA_PRESET_ID = "vanilla";
    boolean DEFAULT_CUSTOM_MAIN_MENU_ENABLED = true;

    double getPanoramaSpeed();
    int getGuiFpsLimit();
    float getGuiScale();
    String getSelectedPanoramaPresetId();
    boolean isCustomMainMenuEnabled();
    void resetToDefaults();
    void applyConfig(double speed, int fps, float scale, String presetId, boolean customMenu);
    void applyLegacyScaleV2Config(double speed, int fps, String presetId, boolean customMenu);
    void applyLegacyScaleV1Config(double speed, int fps, String presetId, boolean customMenu);
}
