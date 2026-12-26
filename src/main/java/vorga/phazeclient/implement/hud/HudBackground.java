package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.Consumable;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;
import vorga.phazeclient.implement.features.modules.hud.PvpStatsHud;
import vorga.phazeclient.implement.features.modules.hud.RectHudModule;
import vorga.phazeclient.implement.features.modules.hud.ScoreboardHud;

import static vorga.phazeclient.implement.hud.HudPaint.approachColorExp;
import static vorga.phazeclient.implement.hud.HudPaint.blendARGB;
import static vorga.phazeclient.implement.hud.HudPaint.getClampedHudCornerRadius;
import static vorga.phazeclient.implement.hud.HudPaint.renderSolidHudBackground;
import static vorga.phazeclient.implement.hud.HudPaint.withAlpha;

final class HudBackground {
    private HudBackground() {}

    static void draw(DrawContext context, MinecraftClient client, HudState state, HudFrame frame) {
        RectHudModule module = state.owner;
        if (module instanceof ScoreboardHud || !module.drawsBackground()) return;
        if (module instanceof Consumable consumable && !consumable.grouped.isValue()) return;
        int target = module.getResolvedBackgroundColor(client);
        state.backgroundColor = state.backgroundInitialized
                ? approachColorExp(state.backgroundColor, target, 12, frame.deltaSeconds()) : target;
        state.backgroundInitialized = true;
        if (module instanceof KeystrokesHud) return; // Each key draws its own shape.
        float baseWidth = state.baseWidth, baseHeight = state.baseHeight;
        PvpStatsHud stats = module instanceof PvpStatsHud panel ? panel : null;
        int tile = stats == null ? 0 : stats.attachedIconSize();
        int tileX = tile == 0 ? 0 : stats.iconX();
        int listX = tile == 0 ? 0 : stats.listX();
        float listWidth = baseWidth - tile;
        float radius = Math.max(0, module.backgroundBlurRadius.getValue());
        if (radius > 0) {
            float safeScale = Math.max(module.getRenderHudScale(), 1);
            float quality = getOptimizedHudBlurQuality(radius);
            long key = makeHudBlurStateKey(radius, safeScale, listX, 0, listWidth, baseHeight);
            if (tile > 0) key ^= makeHudBlurStateKey(radius, safeScale, tileX, 0, tile, tile);
            Blur.INSTANCE.registerHudBlurState(state.blurSlot, key);
            if (quality > 0 && listWidth > 1.5f && baseHeight > 1.5f) {
                blurPanel(context, module, listX, listWidth, baseHeight, quality);
                if (tile > 0) blurPanel(context, module, tileX, tile, tile, quality);
            }
        }
        int color = state.backgroundColor;
        if (frame.chatEditing()) color = blendARGB(color, withAlpha(0xFFFFFF, (int) (30 * state.hover)));
        fill(context, module, listX, listWidth, baseHeight, color);
        if (tile > 0) fill(context, module, tileX, tile, tile, color);
    }

    private static void fill(DrawContext context, RectHudModule panel, float x, float width, float height, int color) {
        renderSolidHudBackground(context, x, 0, width, height, color, panel.cornerRounding.getValue());
        HudPaint.drawBorder(context, panel, x, 0, width, height);
    }

    private static void blurPanel(DrawContext context, RectHudModule module, float x, float width, float height, float quality) {
        Blur.INSTANCE.renderCached(ShapeProperties.create(context.getMatrices(), x, 0, width, height)
                .round(getClampedHudCornerRadius(module.cornerRounding.getValue(), width, height))
                .softness(0).quality(quality).color(0xFFFFFFFF).build());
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

    static long makeHudBlurStateKey(float normalizedRadius, float safeScale, float x, float y, float width, float height) {
        long h = 0x9E3779B97F4A7C15L;
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(normalizedRadius, 100.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(safeScale, 100.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(x, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(y, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(width, 1000.0f);
        h = (h * 0x100000001B3L) ^ quantizeBlurKeyPart(height, 1000.0f);
        return h;
    }

    private static long quantizeBlurKeyPart(float value, float precision) {
        return Math.round(value * precision);
    }
}
