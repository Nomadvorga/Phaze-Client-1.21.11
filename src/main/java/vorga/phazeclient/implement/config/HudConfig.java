package vorga.phazeclient.implement.config;

import com.google.gson.JsonObject;
import vorga.phazeclient.implement.features.modules.hud.BossBarHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;

/** Persist a HUD transform once, regardless of which profile container owns it. */
public final class HudConfig {
    private HudConfig() {}

    public static void write(RectHudModule hud, JsonObject data) {
        data.addProperty("hud_x_ratio", hud.getHudXRatio());
        data.addProperty("hud_y_ratio", hud.getHudYRatio());
        data.addProperty("hud_x", hud.getHudX());
        data.addProperty("hud_y", hud.getHudY());
        data.addProperty("hud_ref_w", hud.getHudRefWidth());
        data.addProperty("hud_ref_h", hud.getHudRefHeight());
        data.addProperty("hud_layout_w", hud.getHudLayoutWidth());
        data.addProperty("hud_layout_h", hud.getHudLayoutHeight());
        data.addProperty("hud_scale", hud.getHudScale());
        if (hud instanceof ScoreboardHud sidebar) data.addProperty("hud_auto_position", !sidebar.isPositionInitialized());
        else if (hud instanceof BossBarHud bar) data.addProperty("hud_auto_position", bar.isHudPositionAutomatic());
        else if (hud.followsHudAnchor()) data.addProperty("hud_auto_position", true);
    }

    public static Runnable prepare(RectHudModule hud, JsonObject data, int screenWidth, int screenHeight) {
        boolean pixels = data.has("hud_x") && data.has("hud_y");
        boolean reference = data.has("hud_ref_w") && data.has("hud_ref_h");
        boolean extent = pixels && reference && data.has("hud_layout_w") && data.has("hud_layout_h");
        // Files predating layout extents used ratios as the authoritative coordinates.
        boolean ratios = !extent && data.has("hud_x_ratio") && data.has("hud_y_ratio");
        float x = ratios || pixels ? ConfigScalars.finite(data.get(ratios ? "hud_x_ratio" : "hud_x")) : 0;
        float y = ratios || pixels ? ConfigScalars.finite(data.get(ratios ? "hud_y_ratio" : "hud_y")) : 0;
        int width = reference ? ConfigScalars.integer(data.get("hud_ref_w")) : screenWidth;
        int height = reference ? ConfigScalars.integer(data.get("hud_ref_h")) : screenHeight;
        float layoutWidth = extent ? ConfigScalars.finite(data.get("hud_layout_w")) : 0;
        float layoutHeight = extent ? ConfigScalars.finite(data.get("hud_layout_h")) : 0;
        Float scale = data.has("hud_scale") ? ConfigScalars.finite(data.get("hud_scale")) : null;
        Boolean automatic = data.has("hud_auto_position") ? ConfigScalars.bool(data.get("hud_auto_position")) : null;
        return () -> {
            hud.setHudLayoutSize(0, 0);
            if (ratios) hud.setHudPositionRatio(x, y);
            else if (pixels) hud.setHudPosition(x, y, width, height);
            else hud.resetHudTransform();
            if (extent) hud.setHudLayoutSize(layoutWidth, layoutHeight);
            if (scale != null) hud.setHudScale(scale);
            if (Boolean.TRUE.equals(automatic)) {
                hud.restoreHudAnchor();
                if (hud instanceof BossBarHud bar) bar.resetAutomaticPosition();
            }
            if (hud instanceof ScoreboardHud sidebar) sidebar.restorePositionMode(automatic);
        };
    }
}
