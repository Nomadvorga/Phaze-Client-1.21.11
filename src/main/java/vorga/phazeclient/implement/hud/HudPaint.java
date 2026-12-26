package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.system.hud.HudRoundedBackground;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;

import vorga.phazeclient.implement.features.modules.hud.ArmorHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;

final class HudPaint {
    private HudPaint() { }
    static int withAlpha(int rgb, int alpha) { return MathHelper.clamp(alpha, 0, 255) << 24 | rgb & 0xFFFFFF; }
    static float getClampedHudCornerRadius(float radius, float width, float height) {
        return HudBackgroundSettings.cornerRadius(radius, width, height);
    }
    static void renderSolidHudBackground(DrawContext context, float x, float y, float width, float height, int color, float requestedRadius) {
        float radius = getClampedHudCornerRadius(requestedRadius, width, height);
        if (radius <= 0.01F) context.fill(Math.round(x), Math.round(y), Math.round(x + width), Math.round(y + height), color);
        else HudRoundedBackground.draw(context, x, y, width, height, color, radius);
    }
    static void drawBorder(DrawContext ctx, RectHudModule panel, float x, float y, float width, float height) {
        if (panel.background.isValue() && panel.border.isValue()) {
            drawBorder(ctx, x, y, width, height, panel.borderColor.getColor(), panel.borderThickness.getValue(), panel.cornerRounding.getValue());
        }
    }

    static void drawBorder(DrawContext ctx, ArmorHud panel, float x, float y, float width, float height) {
        if (panel.background.isValue() && panel.border.isValue()) {
            drawBorder(ctx, x, y, width, height, panel.borderColor.getColor(), panel.borderThickness.getValue(), panel.cornerRounding.getValue());
        }
    }

    // Half-unit scanlines keep translucent corners from being painted twice.
    static void drawBorder(DrawContext ctx, float x, float y, float width, float height, int color, float thickness, float radius) {
        int w = Math.round(2 * width), h = Math.round(2 * height);
        int edge = Math.min(Math.min(w, h) / 2, Math.round(thickness * 2));
        if (edge <= 0 || (color >>> 24) == 0) return;
        int r = Math.min(Math.min(w, h) / 2, Math.round(2 * getClampedHudCornerRadius(radius, width, height)));
        int cap = Math.max(r, edge);
        var matrices = ctx.getMatrices();
        matrices.pushMatrix();
        matrices.translate(x, y);
        matrices.scale(0.5f, 0.5f);
        if (r == 0) {
            ctx.fill(0, 0, w, edge, color);
            ctx.fill(0, h - edge, w, h, color);
        } else {
            for (int line = 0; line < cap; line++) {
                int outer = inset(r, line);
                int inner = edge + inset(r - edge, line - edge);
                for (int side = 0; side < 2; side++) {
                    int row = side == 0 ? line : h - 1 - line;
                    if (line < edge) ctx.fill(outer, row, w - outer, row + 1, color);
                    else {
                        ctx.fill(outer, row, inner, row + 1, color);
                        ctx.fill(w - inner, row, w - outer, row + 1, color);
                    }
                }
            }
        }
        if (h > 2 * cap) {
            ctx.fill(0, cap, edge, h - cap, color);
            ctx.fill(w - edge, cap, w, h - cap, color);
        }
        matrices.popMatrix();
    }

    private static int inset(int radius, int row) {
        if (row < 0 || row >= radius) return 0;
        double dy = radius - row - 0.5;
        return radius - (int) Math.round(Math.sqrt(radius * radius - dy * dy));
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
    static int approachColorExp(int current, int target, float speed, float dt) {
        if (current == target) return target;
        float t = 1 - (float) Math.exp(-speed * dt);
        int result = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = current >>> shift & 255, b = target >>> shift & 255;
            result |= MathHelper.clamp(Math.round(a + (b - a) * t), 0, 255) << shift;
        }
        return result;
    }
}
