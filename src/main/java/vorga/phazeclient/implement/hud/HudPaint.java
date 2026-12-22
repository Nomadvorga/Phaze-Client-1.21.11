package vorga.phazeclient.implement.hud;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.system.hud.HudRoundedBackground;
import vorga.phazeclient.api.system.hud.HudBackgroundSettings;

/** Batched backgrounds and shared colour math; no per-widget textures. */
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
    static void drawOutlineNoOverlap(DrawContext context, int x, int y, int width, int height, int color) {
        if (width <= 2 || height <= 2) return;
        context.fill(x, y, x + width, y + 1, color);
        context.fill(x, y + height - 1, x + width, y + height, color);
        context.fill(x, y + 1, x + 1, y + height - 1, color);
        context.fill(x + width - 1, y + 1, x + width, y + height - 1, color);
    }
    static void drawOuterOutline(DrawContext context, float x, float y, float width, float height, int thickness, int color) {
        if (thickness <= 0) return;
        // Snap each edge independently so fractional HUD bounds don't add a gap outside the background.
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
