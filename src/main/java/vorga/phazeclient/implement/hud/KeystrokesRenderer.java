package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.api.system.hud.BatchedHudBuffer;
import vorga.phazeclient.api.system.shape.ShapeProperties;
import vorga.phazeclient.api.system.shape.implement.Blur;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;

import java.util.List;

import static vorga.phazeclient.implement.hud.HudPaint.getClampedHudCornerRadius;

/** Stable keys share the HUD capture. During input only their blur stays in the capture. */
final class KeystrokesRenderer {
    private final HudClicks clicks;
    private final KeyOverlay overlay = new KeyOverlay();
    private KeyLayout keyLayout;
    private int keyLayoutSignature;
    private List<ShapeProperties> keyBlurRects;
    private boolean capturedOverlay;

    private void prepareKeys(KeystrokesHud module) {
        int signature = KeyLayout.signature(module);
        if (keyLayout != null && signature == keyLayoutSignature) return;
        keyLayoutSignature = signature;
        keyLayout = KeyLayout.of(module);
        keyBlurRects = null;
    }

    KeystrokesRenderer(HudClicks clicks) { this.clicks = clicks; }

    void reset() {
        capturedOverlay = false;
        overlay.reset();
    }

    void advance(MinecraftClient client, boolean left, boolean right, long now) {
        KeystrokesHud module = KeystrokesHud.getInstance();
        if (!CustomHudRenderer.registered(module)) return;
        if (capturedOverlay && (!module.isEnabled() || CustomHudRenderer.hiddenWhileTyping(module))) {
            BatchedHudBuffer.INSTANCE.invalidate();
            capturedOverlay = false;
        }
        if (!module.isEnabled()) return;
        prepareKeys(module);
        boolean changed = overlay.advance(client, module, keyLayout, left, right, now, clicks);
        // One fresh capture removes the old buttons before the first live frame. Further
        // taps, release fades and CPS changes do not force the entire HUD to refresh.
        if (capturedOverlay && (changed || overlay.isLive())) {
            BatchedHudBuffer.INSTANCE.invalidate();
        }
    }

    void drawPanel(DrawContext context, MinecraftClient client, KeystrokesHud module, HudFrame frame, boolean cached) {
        capturedOverlay = false;
        if (keyLayout.boxes().isEmpty()) return;
        HudState origin = HudPanelPainter.renderRectHud(context, client, module, "", frame, keyLayout.width(), keyLayout.height());
        capturedOverlay = cached && !overlay.isLive() && CustomHudRenderer.LAYERS.selected() != origin;
        draw(context, client, module, origin, frame.inverseGuiScale(), true, !cached || capturedOverlay);
    }

    void drawLive(DrawContext context, MinecraftClient client, float inverseGuiScale) {
        if (capturedOverlay) return;
        KeystrokesHud module = KeystrokesHud.getInstance();
        if (!CustomHudRenderer.registered(module) || !module.isEnabled() || CustomHudRenderer.hiddenWhileTyping(module)) return;
        HudState origin = CustomHudRenderer.stateFor(module);
        if (!origin.valid) return;
        if (!keyLayout.boxes().isEmpty()) draw(context, client, module, origin, inverseGuiScale, false, true);
    }

    private void draw(DrawContext context, MinecraftClient client, KeystrokesHud module, HudState origin,
                      float inverseGuiScale, boolean background, boolean keys) {
        float quality = background && module.background.isValue()
                ? HudBackground.getOptimizedHudBlurQuality(module.backgroundBlurRadius.getValue()) : 0;
        if (!keys && quality <= 0) return;
        var matrices = context.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.scale(inverseGuiScale, inverseGuiScale);
            matrices.translate(origin.x, origin.y);
            float scale = module.getRenderHudScale();
            matrices.scale(scale, scale);
            if (quality > 0) renderKeystrokeButtonBlur(context, module, quality);
            if (keys) overlay.draw(context, client, module, keyLayout, origin.backgroundColor);
        } finally {
            matrices.popMatrix();
        }
    }

    private void renderKeystrokeButtonBlur(DrawContext context, KeystrokesHud module, float blurQuality) {
        if (keyBlurRects == null) {
            keyBlurRects = keyLayout.boxes().stream()
                    .map(box -> createKeystrokeBlurRect(box.x(), box.y(), box.width(), box.height())).toList();
        }
        float rounding = module.cornerRounding.getValue();
        for (int i = 0; i < keyBlurRects.size(); i++) {
            ShapeProperties shape = keyBlurRects.get(i);
            shape.setMatrix(context.getMatrices());
            shape.setQuality(blurQuality);
            shape.getRound().set(getClampedHudCornerRadius(rounding, shape.getWidth(), shape.getHeight()));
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
