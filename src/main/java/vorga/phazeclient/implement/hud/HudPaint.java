package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.system.hud.HudBlurBackground;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;

import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

final class HudPaint {
    private HudPaint() { }
    static int withAlpha(int rgb, int alpha) { return MathHelper.clamp(alpha, 0, 255) << 24 | rgb & 0xFFFFFF; }
    static float getClampedHudCornerRadius(float radius, float width, float height) {
        return HudBackgroundSettings.cornerRadius(radius, width, height);
    }
    static void renderSolidHudBackground(DrawContext context, float x, float y, float width, float height, int color, float requestedRadius) {
        drawPanel(context, x, y, width, height, color, 0, 0, requestedRadius);
    }

    static void drawPanel(DrawContext context, float x, float y, float width, float height,
                          int fill, int border, float thickness, float requestedRadius) {
        if (width <= 0 || height <= 0) return;
        boolean stroke = thickness > 0 && border >>> 24 != 0;
        if (!stroke && fill >>> 24 == 0) return;
        float radius = getClampedHudCornerRadius(requestedRadius, width, height);
        if (!stroke && radius <= 0.01f) {
            context.fill(Math.round(x), Math.round(y), Math.round(x + width), Math.round(y + height), fill);
            return;
        }
        HudBlurBackground.drawSolid(context, x, y, width, height, fill, border, thickness, radius);
    }

    static void drawBorder(DrawContext ctx, RectHudModule panel, float x, float y, float width, float height) {
        if (panel.background.isValue() && panel.border.isValue()) {
            drawBorder(ctx, x, y, width, height, panel.borderColor.getColor(), panel.borderThickness.getValue(), panel.cornerRounding.getValue());
        }
    }

    static void drawBorder(DrawContext ctx, float x, float y, float width, float height, int color, float thickness, float radius) {
        drawPanel(ctx, x, y, width, height, 0, color, thickness, radius);
    }

    static void drawOutlineNoOverlap(DrawContext context, int x, int y, int width, int height, int color) {
        if (width <= 2 || height <= 2) return;
        context.fill(x, y, x + width, y + 1, color);
        context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y + 1, x + 1, y + height - 1, color);
        context.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
    }
    static void drawOuterOutline(DrawContext context, float x, float y, float width, float height, int thickness, int color) {
        if (thickness <= 0) return;
        int left = Math.round(x), top = Math.round(y);
        int right = Math.round(x + width), bottom = Math.round(y + height);
        context.fill(left - thickness, top - thickness, right + thickness, top, color);
        context.fill(left - thickness, bottom, right + thickness, bottom + thickness, color);
        context.fill(left - thickness, top, left, bottom, color);
        context.fill(right, top, right + thickness, bottom, color);
    }
    static int blendARGB(int base, int over) {
        float oa = (over >>> 24) / 255F;
        if (oa <= 0) return base;
        float ba = (base >>> 24) / 255F, out = oa + ba * (1 - oa);
        if (out <= 0) return 0;
        int result = MathHelper.clamp(Math.round(out * 255), 0, 255) << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            int a = base >>> shift & 255, b = over >>> shift & 255;
            result |= MathHelper.clamp(Math.round((b * oa + a * ba * (1 - oa)) / out), 0, 255) << shift;
        }
        return result;
    }
}
