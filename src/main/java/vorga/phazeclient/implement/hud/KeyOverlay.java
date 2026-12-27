package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;

import java.util.Locale;

import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderHudTextColored;

final class KeyOverlay {
    private final KeyPulse[] states = new KeyPulse[KeystrokesHud.KEY_COUNT];
    private static final String[] ARROWS = {"↑", "←", "↓", "→"};

    KeyOverlay() { java.util.Arrays.setAll(states, i -> new KeyPulse()); }

    void advance(MinecraftClient client, boolean left, boolean right, long now) {
        var panel = KeystrokesHud.getInstance();
        if (!panel.isEnabled()) return;
        boolean game = client.currentScreen == null && client.isWindowFocused() && client.player != null && client.world != null;
        for (int key = 0; key < states.length; key++) {
            boolean pressed = game && switch (key) {
                case 0 -> client.options.forwardKey.isPressed();
                case 1 -> client.options.leftKey.isPressed();
                case 2 -> client.options.backKey.isPressed();
                case 3 -> client.options.rightKey.isPressed();
                case 4 -> left;
                case 5 -> right;
                case 6 -> client.options.jumpKey.isPressed();
                default -> throw new IllegalStateException("Unexpected key index " + key);
            };
            states[key].advance(pressed, panel.animation, now);
        }
    }

    void draw(DrawContext ctx, MinecraftClient client, KeystrokesHud panel, KeyLayout layout, int idle, int left, int right) {
        var options = panel.animation;
        int pressed = panel.pressedFill.getColor();
        int normalText = panel.textColor.getColor(), pressedText = panel.pressedText.getColor();
        boolean shadow = panel.textShadow.isValue();
        for (var b : layout.boxes()) {
            int index = b.key();
            var state = states[index];
            if (panel.background.isValue()) {
                HudPaint.renderSolidHudBackground(ctx, b.x(), b.y(), b.width(), b.height(),
                        state.background(options, idle, pressed), panel.cornerRounding.getValue());
            }
            if (options.animate.isValue()) state.draw(ctx, client, b, options, pressed);
            if (panel.innerBorder.isValue()) HudPaint.drawBorder(ctx, panel, b.x(), b.y(), b.width(), b.height());
            int color = state.isDown() ? pressedText : normalText;
            if (index == 6) {
                drawSpace(ctx, b, panel.spaceThickness.getValue(), color, shadow);
                continue;
            }
            boolean cps = index == 4 && panel.leftCps.isValue() || index == 5 && panel.rightCps.isValue();
            String label = index < 4 ? movementLabel(client, index, panel.arrows.isValue()) : b.label();
            float line = client.textRenderer.fontHeight;
            float baseline = (b.height() - line) * .5f + 1;
            float normalSize = HUD_TEXT_SIZE;
            if (cps) {
                int amount = index == 4 ? left : right;
                float scale = Math.min(1, b.height() / 18f);
                baseline = (b.height() - line * scale) * .25f;
                normalSize *= scale;
                centered(ctx, client, b, amount + " CPS", b.height() - (line - 2) * scale, HUD_TEXT_SIZE * .6f * scale, color, shadow);
            }
            centered(ctx, client, b, label, baseline, normalSize, color, shadow);
        }
        if (panel.background.isValue() && panel.border.isValue() && !panel.innerBorder.isValue()) {
            drawContour(ctx, panel, layout);
        }
    }

    private static String movementLabel(MinecraftClient client, int key, boolean arrows) {
        if (arrows) return ARROWS[key];
        var binding = switch (key) {
            case 0 -> client.options.forwardKey;
            case 1 -> client.options.leftKey;
            case 2 -> client.options.backKey;
            default -> client.options.rightKey;
        };
        return binding.getBoundKeyLocalizedText().getString().toUpperCase(Locale.ROOT);
    }

    private static void centered(DrawContext ctx, MinecraftClient client, KeyLayout.Box b, String label, float y,
                                 float size, int color, boolean shadow) {
        float width = getHudTextWidth(client, label, size);
        float fit = Math.min(1, (b.width() - 2) / Math.max(1, width));
        renderHudTextColored(ctx, client, label, b.x() + (b.width() - width * fit) * .5f,
                b.y() + y + size * (1 - fit) * .5f, size * fit, shadow, color);
    }

    private static void drawSpace(DrawContext ctx, KeyLayout.Box b, float thickness, int color, boolean shadow) {
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        try {
            float height = Math.min(thickness, b.height() - (shadow ? 1 : 0));
            matrix.translate(b.x() + b.width() / 3, b.y() + Math.min(3, b.height() - height - (shadow ? 1 : 0)));
            matrix.scale(.25f, .25f);
            int w = Math.round(b.width() * 4 / 3), h = Math.round(height * 4);
            if (shadow) ctx.fill(4, 4, w + 4, h + 4, 0xFF000000 | (color & 0xFCFCFC) >>> 2);
            ctx.fill(0, 0, w, h, color);
        } finally { matrix.popMatrix(); }
    }

    private static void drawContour(DrawContext ctx, KeystrokesHud panel, KeyLayout layout) {
        if (!panel.movement.isValue()) {
            HudPaint.drawBorder(ctx, panel, 0, 0, layout.width(), layout.height());
            return;
        }
        var matrix = ctx.getMatrices();
        matrix.pushMatrix();
        try {
            matrix.scale(.5f, .5f);
            int top = 2 * (layout.size() + 1), width = Math.round(layout.width() * 2), height = Math.round(layout.height() * 2);
            int t = Math.round(panel.borderThickness.getValue() * 2), color = panel.borderColor.getColor();
            int right = width - top;
            ctx.fill(top, 0, right, t, color);
            ctx.fill(top, t, top + t, top, color);
            ctx.fill(right - t, t, right, top, color);
            ctx.fill(0, top, top + t, top + t, color);
            ctx.fill(right - t, top, width, top + t, color);
            ctx.fill(0, top + t, t, height - t, color);
            ctx.fill(width - t, top + t, width, height - t, color);
            ctx.fill(0, height - t, width, height, color);
        } finally { matrix.popMatrix(); }
    }
}
