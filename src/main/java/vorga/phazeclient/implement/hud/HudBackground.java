package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.features.modules.hud.PvpStatsHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;

import static vorga.phazeclient.implement.hud.HudPaint.blendARGB;
import static vorga.phazeclient.implement.hud.HudPaint.getClampedHudCornerRadius;
import static vorga.phazeclient.implement.hud.HudPaint.withAlpha;

final class HudBackground {
    private HudBackground() {}

    static void draw(DrawContext context, MinecraftClient client, HudState state, HudFrame frame) {
        RectHudModule module = state.owner;
        if (module instanceof ScoreboardHud || !module.drawsBackground()) return;
        if (module instanceof Consumable consumable && !consumable.grouped.isValue()) return;
        int target = module.getResolvedBackgroundColor(client);
        state.backgroundColor = state.background.sample(target, frame.nowNs());
        state.animating |= state.background.active();
        if (module instanceof KeystrokesHud) return; // Each key draws its own shape.
        float baseWidth = state.baseWidth, baseHeight = state.baseHeight;
        PvpStatsHud stats = module instanceof PvpStatsHud panel ? panel : null;
        int tile = stats == null ? 0 : stats.attachedIconSize();
        int tileX = tile == 0 ? 0 : stats.iconX();
        int listX = tile == 0 ? 0 : stats.listX();
        float listWidth = baseWidth - tile;
        float quality = getOptimizedHudBlurQuality(module.backgroundBlurRadius.getValue());
        int color = state.backgroundColor;
        if (frame.chatEditing()) color = blendARGB(color, withAlpha(0xFFFFFF, (int) (30 * state.hover)));
        int border = module.border.isValue() ? module.borderColor.getColor() : 0;
        float thickness = border >>> 24 == 0 ? 0 : module.borderThickness.getValue();
        panel(context, state, listX, listWidth, baseHeight, color, border, thickness, quality);
        if (tile > 0) panel(context, state, tileX, tile, tile, color, border, thickness, quality);
    }

    private static void panel(DrawContext context, HudState state, float x, float width, float height,
                              int fill, int border, float thickness, float quality) {
        float radius = state.owner.cornerRounding.getValue();
        if (quality > 0 && width > 1.5f && height > 1.5f && Blur.INSTANCE.renderCachedPanel(
                state.shape(context.getMatrices(), x, 0, width, height,
                        getClampedHudCornerRadius(radius, width, height), quality), fill, border, thickness)) return;
        HudPaint.drawPanel(context, x, 0, width, height, fill, border, thickness, radius);
    }

    static float getOptimizedHudBlurQuality(float normalizedBlurRadius) {
        float radius = Math.max(0.0f, normalizedBlurRadius);
        if (radius <= 0.001f) {
            return 0.0f;
        }

        float t = MathHelper.clamp(radius / 32.0f, 0.0f, 1.0f);
        float strength = MathHelper.lerp(t, 0.14f, 0.34f);
        return radius * strength;
    }
}
