package vorga.phazeclient.implement.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.Language;
import vorga.phazeclient.implement.features.modules.hud.KeystrokesHud;

import java.util.Locale;
import java.util.Objects;

import static vorga.phazeclient.implement.hud.HudStyle.HUD_TEXT_SIZE;
import static vorga.phazeclient.implement.hud.HudTextDraw.getHudTextWidth;
import static vorga.phazeclient.implement.hud.HudTextDraw.renderHudTextColored;

final class KeyOverlay {
    private final KeyPulse[] states = new KeyPulse[KeystrokesHud.KEY_COUNT];
    private static final String[] ARROWS = {"↑", "←", "↓", "→"};
    private final String[] bindings = new String[4];
    private final Label[] labels = new Label[6];
    private final Label[] counters = new Label[2];
    private final int[] counts = {-1, -1};
    private Language language;
    private long widthRevision;
    private KeyLayout layout;
    private boolean live;

    KeyOverlay() { java.util.Arrays.setAll(states, i -> new KeyPulse()); }

    void reset() {
        live = false;
        language = null;
        layout = null;
        for (KeyPulse state : states) state.reset();
    }

    boolean isLive() { return live; }

    boolean advance(MinecraftClient client, KeystrokesHud panel, KeyLayout layout, boolean left, boolean right,
                    long now, HudClicks clicks) {
        boolean game = client.currentScreen == null && client.isWindowFocused() && client.player != null && client.world != null;
        boolean movement = panel.movement.isValue(), mouse = panel.clicks.isValue(), jump = panel.jump.isValue();
        boolean changed = false;
        live = false;
        for (int key = 0; key < states.length; key++) {
            boolean pressed = game && switch (key) {
                case 0, 1, 2, 3 -> movementKey(client, key).isPressed();
                case 4 -> left;
                case 5 -> right;
                case 6 -> client.options.jumpKey.isPressed();
                default -> throw new IllegalStateException("Unexpected key index " + key);
            };
            KeyPulse pulse = states[key];
            boolean edge = pulse.isDown() != pressed;
            pulse.advance(pressed, panel.animation, now);
            if (key < 4 ? movement : key < 6 ? mouse : jump) {
                changed |= edge;
                live |= pulse.isAnimating();
            }
        }
        return prepareLabels(client, panel, layout, clicks) || changed;
    }

    private boolean prepareLabels(MinecraftClient client, KeystrokesHud panel, KeyLayout next, HudClicks clicks) {
        Language current = Language.getInstance();
        long revision = HudTextDraw.widthRevision();
        boolean rebuild = layout != next || current != language || widthRevision != revision;
        boolean changed = rebuild;
        boolean arrows = panel.arrows.isValue();
        float line = client.textRenderer.fontHeight;
        var boxes = next.boxes();
        for (int i = 0; i < boxes.size(); i++) {
            var box = boxes.get(i);
            int key = box.key();
            if (key == 6) continue;
            if (key < 4) {
                KeyBinding binding = movementKey(client, key);
                String id = arrows ? null : binding.getBoundKeyTranslationKey();
                if (!rebuild && Objects.equals(id, bindings[key])) continue;
                bindings[key] = id;
                String text = arrows ? ARROWS[key] : binding.getBoundKeyLocalizedText().getString().toUpperCase(Locale.ROOT);
                labels[key] = centered(client, box, text, (box.height() - line) * .5f + 1, HUD_TEXT_SIZE);
            } else {
                int button = key - 4;
                int amount = key == 4 ? (panel.leftCps.isValue() ? clicks.left(false) : -1)
                        : (panel.rightCps.isValue() ? clicks.right() : -1);
                live |= amount > 0;
                if (!rebuild && amount == counts[button]) continue;
                boolean cps = amount >= 0;
                float scale = cps ? Math.min(1, box.height() / 18f) : 1;
                if (rebuild || cps != (counts[button] >= 0)) {
                    float y = cps ? (box.height() - line * scale) * .25f : (box.height() - line) * .5f + 1;
                    labels[key] = centered(client, box, box.label(), y, HUD_TEXT_SIZE * scale);
                }
                counts[button] = amount;
                counters[button] = cps ? centered(client, box, amount + " CPS", box.height() - (line - 2) * scale,
                        HUD_TEXT_SIZE * .6f * scale) : null;
            }
            changed = true;
        }
        layout = next;
        language = current;
        widthRevision = revision;
        return changed;
    }

    void draw(DrawContext ctx, MinecraftClient client, KeystrokesHud panel, KeyLayout layout, int idle) {
        var options = panel.animation;
        int pressed = panel.pressedFill.getColor();
        int normalText = panel.textColor.getColor(), pressedText = panel.pressedText.getColor();
        boolean shadow = panel.textShadow.isValue();
        boolean background = panel.background.isValue();
        boolean border = background && panel.border.isValue();
        boolean inner = border && panel.innerBorder.isValue();
        int stroke = inner ? panel.borderColor.getColor() : 0;
        float thickness = inner ? panel.borderThickness.getValue() : 0;
        float radius = panel.cornerRounding.getValue();
        var boxes = layout.boxes();
        for (int i = 0; i < boxes.size(); i++) {
            var b = boxes.get(i);
            int index = b.key();
            var state = states[index];
            boolean effect = state.count() > 0;
            if (background) {
                HudPaint.drawPanel(ctx, b.x(), b.y(), b.width(), b.height(), state.background(options, idle, pressed),
                        effect ? 0 : stroke, thickness, radius);
            }
            if (effect) {
                state.draw(ctx, client, b, options, pressed);
                if (inner) HudPaint.drawBorder(ctx, b.x(), b.y(), b.width(), b.height(), stroke, thickness, radius);
            }
            int color = state.isDown() ? pressedText : normalText;
            if (index == 6) {
                drawSpace(ctx, b, panel.spaceThickness.getValue(), color, shadow);
                continue;
            }
            if (index >= 4 && counters[index - 4] != null) counters[index - 4].draw(ctx, client, color, shadow);
            labels[index].draw(ctx, client, color, shadow);
        }
        if (border && !inner) drawContour(ctx, panel, layout);
    }

    private static KeyBinding movementKey(MinecraftClient client, int key) {
        return switch (key) {
            case 0 -> client.options.forwardKey;
            case 1 -> client.options.leftKey;
            case 2 -> client.options.backKey;
            default -> client.options.rightKey;
        };
    }

    private record Label(String text, float x, float y, float size) {
        void draw(DrawContext ctx, MinecraftClient client, int color, boolean shadow) {
            renderHudTextColored(ctx, client, text, x, y, size, shadow, color);
        }
    }

    private static Label centered(MinecraftClient client, KeyLayout.Box b, String label, float y, float size) {
        float width = getHudTextWidth(client, label, size);
        float fit = Math.min(1, (b.width() - 2) / Math.max(1, width));
        return new Label(label, b.x() + (b.width() - width * fit) * .5f,
                b.y() + y + size * (1 - fit) * .5f, size * fit);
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
