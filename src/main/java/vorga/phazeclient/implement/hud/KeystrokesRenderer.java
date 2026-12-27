package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;

import java.util.List;

import static vorga.phazeclient.implement.hud.HudPaint.getClampedHudCornerRadius;

/** The cached pass owns the blur, while the live pass redraws only the animated overlay. */
final class KeystrokesRenderer {
    private final HudClicks clicks;
    private final KeyOverlay overlay = new KeyOverlay();
    private KeyLayout keyLayout;
    private int keyLayoutSignature;
    private List<ShapeProperties> keyBlurRects;

    private void prepareKeys(KeystrokesHud module) {
        int signature = KeyLayout.signature(module);
        if (keyLayout != null && signature == keyLayoutSignature) return;
        keyLayoutSignature = signature;
        keyLayout = KeyLayout.of(module);
        keyBlurRects = keyLayout.boxes().stream()
                .map(box -> createKeystrokeBlurRect(box.x(), box.y(), box.width(), box.height())).toList();
    }

    KeystrokesRenderer(HudClicks clicks) { this.clicks = clicks; }

    void advance(MinecraftClient client, boolean left, boolean right, long now) {
        overlay.advance(client, left, right, now);
    }

    void drawPanel(DrawContext context, MinecraftClient client, KeystrokesHud module, HudFrame frame, boolean cached) {
        prepareKeys(module);
        if (keyLayout.boxes().isEmpty()) return;
        HudState origin = CustomHudRenderer.renderRectHud(context, client, module, "", frame, keyLayout.width(), keyLayout.height());
        draw(context, client, module, origin, frame.inverseGuiScale(), true, !cached);
    }

    void drawLive(DrawContext context, MinecraftClient client, float inverseGuiScale) {
        KeystrokesHud module = KeystrokesHud.getInstance();
        if (!module.isEnabled() || CustomHudRenderer.hiddenWhileTyping(module)) return;
        HudState origin = CustomHudRenderer.stateFor(module);
        if (!origin.valid) return;
        prepareKeys(module);
        if (!keyLayout.boxes().isEmpty()) draw(context, client, module, origin, inverseGuiScale, false, true);
    }

    private void draw(DrawContext context, MinecraftClient client, KeystrokesHud module, HudState origin,
                      float inverseGuiScale, boolean background, boolean keys) {
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.scale(inverseGuiScale, inverseGuiScale);
            matrices.translate(origin.x, origin.y);
            float scale = module.getRenderHudScale();
            matrices.scale(scale, scale);
            if (background) renderKeystrokeButtonBlur(context, module, scale);
            if (keys) overlay.draw(context, client, module, keyLayout, module.background.isValue() ? origin.backgroundColor : 0,
                    clicks.left(false), clicks.right());
        } finally {
            matrices.popMatrix();
        }
    }

    private void renderKeystrokeButtonBlur(DrawContext context, KeystrokesHud module, float scale) {
        if (!module.background.isValue()) {
            return;
        }
        float blurRadius = Math.max(0.0f, module.backgroundBlurRadius.getValue());
        if (blurRadius <= 0.0f) {
            return;
        }
        float safeScale = Math.max(scale, 1.0f);
        float blurQuality = HudBackground.getOptimizedHudBlurQuality(blurRadius);
        if (blurQuality <= 0.0f) {
            return;
        }
        long blurStateKey = HudBackground.makeHudBlurStateKey(blurRadius, safeScale, 0.0f, 0.0f, keyLayout.width(), keyLayout.height());
        Blur.INSTANCE.registerHudBlurState(CustomHudRenderer.stateFor(module).blurSlot, blurStateKey ^ keyLayoutSignature);
        for (ShapeProperties shape : keyBlurRects) {
            shape.setMatrix(context.getMatrices());
            shape.setQuality(blurQuality);
            shape.getRound().set(getClampedHudCornerRadius(
                    module.cornerRounding.getValue(), shape.getWidth(), shape.getHeight()));
        }
        Blur.INSTANCE.renderCachedBatch(keyBlurRects);
    }

    private static ShapeProperties createKeystrokeBlurRect(float x, float y, float width, float height) {
        return ShapeProperties.create(null, x, y, width, height)
                .round(0.0f)
                .softness(0.0f)
                .color(0xFFFFFFFF)
                .build();
    }
}
