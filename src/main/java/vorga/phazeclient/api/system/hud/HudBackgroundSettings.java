package vorga.phazeclient.api.system.hud;

public final class HudBackgroundSettings {
    private HudBackgroundSettings() {}

    public static float cornerRadius(float setting, float width, float height) {
        return Math.max(0, Math.min(setting * 0.5F, Math.min(width, height) * 0.5F));
    }
}
